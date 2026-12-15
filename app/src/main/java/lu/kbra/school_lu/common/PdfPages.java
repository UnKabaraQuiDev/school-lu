package lu.kbra.school_lu.common;

import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.filter.MissingImageReaderException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.text.PDFTextStripper;

public final class PdfPages implements AutoCloseable {
	private final PDDocument document;
	private final PDFRenderer renderer;
	private final List<Rect> layout;

	public PdfPages(final Path pdf) throws IOException {
		this.document = Loader.loadPDF(pdf.toFile());
		this.renderer = new PDFRenderer(this.document) {
			@Override
			protected PageDrawer createPageDrawer(final PageDrawerParameters parameters) throws IOException {
				final var drawer = new PageDrawer(parameters) {
					@Override
					protected void operatorException(final Operator operator, final List<COSBase> operands, final IOException ex)
							throws IOException {
						if (ex instanceof MissingImageReaderException) {
							throw ex;
						}
						super.operatorException(operator, operands, ex);
					}
				};
				drawer.setAnnotationFilter(this.getAnnotationsFilter());
				return drawer;
			}
		};
		final var pages = new ArrayList<Rect>();
		double y = 0;
		for (final PDPage page : this.document.getPages()) {
			final var crop = page.getCropBox();
			final boolean rotated = page.getRotation() == 90 || page.getRotation() == 270;
			final double width = rotated ? crop.getHeight() : crop.getWidth();
			final double height = rotated ? crop.getWidth() : crop.getHeight();
			pages.add(new Rect(0, y, width, height));
			y += height + 20;
		}
		this.layout = List.copyOf(pages);
	}

	public List<Rect> layout() {
		return this.layout;
	}

	public BufferedImage render(final int page, final float scale, final ImageType type) throws IOException {
		this.renderer.setSubsamplingAllowed(type == ImageType.RGB);
		return this.renderer.renderImage(page, scale, type);
	}

	public float outputScale() throws IOException {
		final List<Double> scales = new ArrayList<>();
		final PDFTextStripper text = new PDFTextStripper() {
			@Override
			protected void writePage() throws IOException {
				if (this.getCharactersByArticle().stream().flatMap(List::stream).anyMatch(position -> !position.getUnicode().isBlank())) {
					return;
				}
				final PDPage page = this.document.getPage(this.getCurrentPageNo() - 1);
				final var scan = new ScanScale(page);
				scan.processPage(page);
				if (scan.scale > 1.0 / 72) {
					scales.add(scan.scale);
				}
			}
		};
		text.writeText(this.document, java.io.Writer.nullWriter());
		if (scales.isEmpty()) {
			return 2;
		}
		scales.sort(Double::compare);
		final int middle = scales.size() / 2;
		return (float) Math.min(2.5, (scales.get(middle) + scales.get((scales.size() - 1) / 2)) / 2);
	}

	@Override
	public void close() throws IOException {
		this.document.close();
	}

	private static final class ScanScale extends PDFGraphicsStreamEngine {
		private final Rectangle2D pageBounds;
		private double scale;

		ScanScale(final PDPage page) {
			super(page);
			final var crop = page.getCropBox();
			this.pageBounds = new Rectangle2D.Double(crop.getLowerLeftX(), crop.getLowerLeftY(), crop.getWidth(), crop.getHeight());
		}

		@Override
		public void drawImage(final PDImage image) {
			if (this.scale > 0) {
				return;
			}
			final var matrix = this.getGraphicsState().getCurrentTransformationMatrix();
			final var transform = matrix.createAffineTransform();
			final var bounds = transform.createTransformedShape(new Rectangle2D.Double(0, 0, 1, 1)).getBounds2D();
			final var intersection = bounds.createIntersection(this.pageBounds);
			if (!intersection.isEmpty() && intersection.getWidth() * intersection.getHeight() >= .99 * this.pageBounds.getWidth()
					* this.pageBounds.getHeight()) {
				final boolean axesSwapped = Math.abs(matrix.getShearY()) > Math.abs(matrix.getScaleX());
				final double pixelsX = axesSwapped ? image.getHeight() : image.getWidth();
				final double pixelsY = axesSwapped ? image.getWidth() : image.getHeight();
				this.scale = (pixelsX / intersection.getWidth() + pixelsY / intersection.getHeight()) / 2;
			}
		}

		// Only image placement is needed. The path is tracked for PDFBox's path operators.
		private final java.awt.geom.Path2D path = new java.awt.geom.Path2D.Double();

		@Override
		public void appendRectangle(final Point2D a, final Point2D b, final Point2D c, final Point2D d) {
			this.path.moveTo(a.getX(), a.getY());
			this.path.lineTo(b.getX(), b.getY());
			this.path.lineTo(c.getX(), c.getY());
			this.path.lineTo(d.getX(), d.getY());
			this.path.closePath();
		}

		@Override
		public void moveTo(final float x, final float y) {
			this.path.moveTo(x, y);
		}

		@Override
		public void lineTo(final float x, final float y) {
			this.path.lineTo(x, y);
		}

		@Override
		public void curveTo(final float a, final float b, final float c, final float d, final float e, final float f) {
			this.path.curveTo(a, b, c, d, e, f);
		}

		@Override
		public Point2D getCurrentPoint() {
			return this.path.getCurrentPoint();
		}

		@Override
		public void closePath() {
			if (this.path.getCurrentPoint() != null) {
				this.path.closePath();
			}
		}

		@Override
		public void endPath() {
			this.path.reset();
		}

		@Override
		public void strokePath() {
			this.path.reset();
		}

		@Override
		public void fillPath(final int rule) {
			this.path.reset();
		}

		@Override
		public void fillAndStrokePath(final int rule) {
			this.path.reset();
		}

		@Override
		public void clip(final int rule) {
		}

		@Override
		public void shadingFill(final org.apache.pdfbox.cos.COSName name) {
		}
	}
}
