package lu.kbra.school_lu;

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

    public PdfPages(Path pdf) throws IOException {
        document = Loader.loadPDF(pdf.toFile());
        renderer = new PDFRenderer(document) {
            @Override
            protected PageDrawer createPageDrawer(PageDrawerParameters parameters) throws IOException {
                var drawer = new PageDrawer(parameters) {
                    @Override
                    protected void operatorException(Operator operator, List<COSBase> operands, IOException ex)
                            throws IOException {
                        if (ex instanceof MissingImageReaderException) {
                            throw ex;
                        }
                        super.operatorException(operator, operands, ex);
                    }
                };
                drawer.setAnnotationFilter(getAnnotationsFilter());
                return drawer;
            }
        };
        var pages = new ArrayList<Rect>();
        double y = 0;
        for (PDPage page : document.getPages()) {
            var crop = page.getCropBox();
            boolean rotated = page.getRotation() == 90 || page.getRotation() == 270;
            double width = rotated ? crop.getHeight() : crop.getWidth();
            double height = rotated ? crop.getWidth() : crop.getHeight();
            pages.add(new Rect(0, y, width, height));
            y += height + 20;
        }
        layout = List.copyOf(pages);
    }

    public List<Rect> layout() { return layout; }

    public BufferedImage render(int page, float scale, ImageType type) throws IOException {
        renderer.setSubsamplingAllowed(type == ImageType.RGB);
        return renderer.renderImage(page, scale, type);
    }

    float outputScale() throws IOException {
        List<Double> scales = new ArrayList<>();
        PDFTextStripper text = new PDFTextStripper() {
            @Override
            protected void writePage() throws IOException {
                if (getCharactersByArticle().stream().flatMap(List::stream)
                        .anyMatch(position -> !position.getUnicode().isBlank())) {
                    return;
                }
                PDPage page = document.getPage(getCurrentPageNo() - 1);
                var scan = new ScanScale(page);
                scan.processPage(page);
                if (scan.scale > 1.0 / 72) {
                    scales.add(scan.scale);
                }
            }
        };
        text.writeText(document, java.io.Writer.nullWriter());
        if (scales.isEmpty()) {
            return 2;
        }
        scales.sort(Double::compare);
        int middle = scales.size() / 2;
        return (float) Math.min(2.5, (scales.get(middle) + scales.get((scales.size() - 1) / 2)) / 2);
    }

    @Override
    public void close() throws IOException {
        document.close();
    }

    private static final class ScanScale extends PDFGraphicsStreamEngine {
        private final Rectangle2D pageBounds;
        private double scale;

        ScanScale(PDPage page) {
            super(page);
            var crop = page.getCropBox();
            pageBounds = new Rectangle2D.Double(crop.getLowerLeftX(), crop.getLowerLeftY(),
                    crop.getWidth(), crop.getHeight());
        }

        @Override
        public void drawImage(PDImage image) {
            if (scale > 0) {
                return;
            }
            var matrix = getGraphicsState().getCurrentTransformationMatrix();
            var transform = matrix.createAffineTransform();
            var bounds = transform.createTransformedShape(new Rectangle2D.Double(0, 0, 1, 1)).getBounds2D();
            var intersection = bounds.createIntersection(pageBounds);
            if (!intersection.isEmpty() && intersection.getWidth() * intersection.getHeight()
                    >= .99 * pageBounds.getWidth() * pageBounds.getHeight()) {
                boolean axesSwapped = Math.abs(matrix.getShearY()) > Math.abs(matrix.getScaleX());
                double pixelsX = axesSwapped ? image.getHeight() : image.getWidth();
                double pixelsY = axesSwapped ? image.getWidth() : image.getHeight();
                scale = (pixelsX / intersection.getWidth() + pixelsY / intersection.getHeight()) / 2;
            }
        }

        // Only image placement is needed. The path is tracked for PDFBox's path operators.
        private final java.awt.geom.Path2D path = new java.awt.geom.Path2D.Double();
        @Override public void appendRectangle(Point2D a, Point2D b, Point2D c, Point2D d) {
            path.moveTo(a.getX(), a.getY());
            path.lineTo(b.getX(), b.getY());
            path.lineTo(c.getX(), c.getY());
            path.lineTo(d.getX(), d.getY());
            path.closePath();
        }
        @Override public void moveTo(float x, float y) { path.moveTo(x, y); }
        @Override public void lineTo(float x, float y) { path.lineTo(x, y); }
        @Override public void curveTo(float a, float b, float c, float d, float e, float f) {
            path.curveTo(a, b, c, d, e, f);
        }
        @Override public Point2D getCurrentPoint() { return path.getCurrentPoint(); }
        @Override public void closePath() { if (path.getCurrentPoint() != null) path.closePath(); }
        @Override public void endPath() { path.reset(); }
        @Override public void strokePath() { path.reset(); }
        @Override public void fillPath(int rule) { path.reset(); }
        @Override public void fillAndStrokePath(int rule) { path.reset(); }
        @Override public void clip(int rule) {}
        @Override public void shadingFill(org.apache.pdfbox.cos.COSName name) {}
    }
}
