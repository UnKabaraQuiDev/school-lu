package lu.kbra.school_lu.categorizer;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;

import org.apache.pdfbox.rendering.ImageType;

import lu.kbra.school_lu.common.PdfPages;

final class ExamPreview extends JPanel implements AutoCloseable {
	private static final long serialVersionUID = 4664509316762284310L;
	private static final double DEFAULT_ZOOM = 1.95;

	private record Page(Path pdf, int index) {
	}

	private record Preview(int count, BufferedImage image, String error) {
	}

	private static final class Job {
		Future<?> future;
		Preview result;
		Future<?> detailFuture;
		BufferedImage detail;

		void cancel() {
			this.future.cancel(false);
			this.clearDetail();
		}

		void clearDetail() {
			if (this.detailFuture != null) {
				this.detailFuture.cancel(false);
				this.detailFuture = null;
				this.detail = null;
			}
		}
	}

	// Pin the first pages of the current and adjacent documents while paging through a PDF.
	private final Map<Page, Job> cache = new LinkedHashMap<>(12, .75f, true);
	private final ThreadPoolExecutor workers = new ThreadPoolExecutor(3, 3, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), task -> {
		final var thread = new Thread(task, "categorizer-pdf");
		thread.setDaemon(true);
		return thread;
	});
	private final JLabel pageLabel = new JLabel("Select a directory of PDFs");
	private final JButton previous = new JButton("Previous page");
	private final JButton next = new JButton("Next page");
	private final JButton fit = new JButton("Fit page");
	private final JButton zoomIn = new JButton("+");
	private final JButton zoomOut = new JButton("−");
	private final JLabel zoomLabel = new JLabel();
	private final Sheet sheet = new Sheet();
	private final JScrollPane scroll = new JScrollPane(this.sheet) {
		@Override
		protected void processMouseWheelEvent(final MouseWheelEvent event) {
			if ((event.isControlDown() || event.isMetaDown()) && ExamPreview.this.fit.isEnabled()) {
				final Point anchor = SwingUtilities.convertPoint(this, event.getPoint(), this.getViewport());
				ExamPreview.this.zoom(ExamPreview.this.zoom * Math.pow(1.25, -event.getPreciseWheelRotation()), anchor);
				event.consume();
			} else {
				super.processMouseWheelEvent(event);
			}
		}
	};
	private Page current;
	private double zoom = ExamPreview.DEFAULT_ZOOM;

	final OcrOverlay overlay;

	ExamPreview(final java.util.function.BiConsumer<ExamOcr.Field, ExamOcr.Box> scan) {
		super(new BorderLayout());
		final var toolbar = new JPanel();
		toolbar.add(this.previous);
		toolbar.add(this.pageLabel);
		toolbar.add(this.next);
		this.add(toolbar, BorderLayout.NORTH);
		final var controls = new JPanel(new FlowLayout(FlowLayout.CENTER, 4, 3));
		controls.add(this.zoomOut);
		controls.add(this.zoomLabel);
		controls.add(this.zoomIn);
		controls.add(this.fit);
		this.zoomLabel.setToolTipText("Zoom relative to fit page");
		this.zoomIn.setToolTipText("Zoom in (Ctrl + mouse wheel up)");
		this.zoomOut.setToolTipText("Zoom out (Ctrl + mouse wheel down)");
		this.overlay = new OcrOverlay(this.sheet, scan);
		controls.add(this.overlay.controls);
		this.add(controls, BorderLayout.SOUTH);
		this.scroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_ALWAYS);
		this.scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_ALWAYS);
		this.scroll.getVerticalScrollBar().setUnitIncrement(24);
		this.scroll.getHorizontalScrollBar().setUnitIncrement(24);
		this.add(this.scroll, BorderLayout.CENTER);
		this.scroll.getViewport().addComponentListener(new ComponentAdapter() {
			@Override
			public void componentResized(final ComponentEvent event) {
				ExamPreview.this.sheet.revalidate();
				ExamPreview.this.sheet.repaint();
			}
		});
		this.previous.addActionListener(event -> this.page(-1));
		this.next.addActionListener(event -> this.page(1));
		this.zoomOut.addActionListener(event -> this.zoom(this.zoom / 1.25, this.center()));
		this.fit.addActionListener(event -> this.zoom(1, this.center()));
		this.zoomIn.addActionListener(event -> this.zoom(this.zoom * 1.25, this.center()));
		this.update();
	}

	void document(final Path pdf, final List<Path> neighbors) {
		this.overlay.page(0);
		this.overlay.show(null, null);
		this.zoom = ExamPreview.DEFAULT_ZOOM;
		this.current = pdf == null ? null : new Page(pdf, 0);
		this.cache.entrySet().removeIf(entry -> {
			if (entry.getKey().index == 0 && (entry.getKey().equals(this.current) || neighbors.contains(entry.getKey().pdf))) {
				return false;
			}
			entry.getValue().cancel();
			return true;
		});
		this.workers.purge();
		if (this.current != null) {
			this.request(this.current);
			neighbors.forEach(path -> this.request(new Page(path, 0)));
		}
		this.update();
		this.scroll.getViewport().setViewPosition(new java.awt.Point());
	}

	private void page(final int step) {
		if (this.current.index != 0) {
			this.cache.get(this.current).clearDetail();
		}
		this.current = new Page(this.current.pdf, this.current.index + step);
		this.overlay.page(this.current.index);
		this.request(this.current);
		this.update();
		this.scroll.getViewport().setViewPosition(new java.awt.Point());
	}

	private void request(final Page page) {
		if (this.cache.get(page) != null) {
			return;
		}
		final var job = new Job();
		this.cache.put(page, job);
		if (this.cache.size() > 8) {
			final Page oldest = this.cache.keySet().stream().filter(key -> key.index != 0).findFirst().orElseThrow();
			this.cache.remove(oldest).cancel();
		}
		this.workers.purge();
		job.future = this.workers.submit(() -> {
			final Preview preview = ExamPreview.render(page, false);
			SwingUtilities.invokeLater(() -> {
				if (this.cache.get(page) == job) {
					job.result = preview;
					if (preview.image != null && page.index == 0) {
						this.requestDetail(page, job);
					}
					if (page.equals(this.current)) {
						this.update();
					}
				}
			});
		});
	}

	private void requestDetail(final Page page, final Job job) {
		if (job.detailFuture != null) {
			return;
		}
		job.detailFuture = this.workers.submit(() -> {
			final Preview result = ExamPreview.render(page, true);
			SwingUtilities.invokeLater(() -> {
				if (this.cache.get(page) == job && job.detailFuture != null) {
					job.detail = result.image;
					if (page.equals(this.current)) {
						this.sheet.repaint();
					}
				}
			});
		});
	}

	private static Preview render(final Page page, final boolean highResolution) {
		try (var pdf = new PdfPages(page.pdf)) {
			final int count = pdf.layout().size();
			if (count == 0) {
				return new Preview(0, null, "The PDF has no pages");
			}
			final var bounds = pdf.layout().get(page.index);
			final double limit = highResolution ? 8_000_000 : 2_000_000;
			final float scale = (float) Math.min(highResolution ? 4 : 1.5, Math.sqrt(limit / bounds.width() / bounds.height()));
			return new Preview(count, pdf.render(page.index, scale, ImageType.RGB), null);
		} catch (final Exception ex) {
			return new Preview(0, null, "Could not render PDF: " + ex.getMessage());
		}
	}

	private Preview preview() {
		final Job job = this.cache.get(this.current);
		return job == null ? null : job.result;
	}

	private void update() {
		final Preview preview = this.preview();
		final boolean rendered = preview != null && preview.image != null;
		this.previous.setEnabled(rendered && this.current.index > 0);
		this.next.setEnabled(rendered && this.current.index + 1 < preview.count);
		this.zoomLabel.setText(Math.round(this.zoom * 100) + "%");
		this.zoomOut.setEnabled(rendered && this.zoom > .5);
		this.zoomIn.setEnabled(rendered && this.zoom < 8);
		if (rendered && this.zoom > 1 && this.current.index != 0) {
			this.requestDetail(this.current, this.cache.get(this.current));
		}
		this.fit.setEnabled(rendered);
		this.pageLabel.setText(this.current == null ? "No PDF selected"
				: preview == null ? "Loading page…"
				: preview.error != null ? "Preview unavailable"
				: this.current.index + 1 + " / " + preview.count);
		this.pageLabel.setToolTipText(preview == null ? null : preview.error);
		this.sheet.revalidate();
		this.sheet.repaint();
	}

	private Point center() {
		final Dimension size = this.scroll.getViewport().getExtentSize();
		return new Point(size.width / 2, size.height / 2);
	}

	private void zoom(final double value, final Point anchor) {
		final var viewport = this.scroll.getViewport();
		final Point position = viewport.getViewPosition();
		final BufferedImage image = this.preview().image;
		final Dimension before = this.sheet.scaled(image);
		final double x = (position.x + anchor.x - this.sheet.getWidth() / 2.0) / before.width;
		final double y = (position.y + anchor.y - this.sheet.getHeight() / 2.0) / before.height;
		this.zoom = Math.max(.5, Math.min(8, value));
		this.update();

		// Apply the new sheet size before restoring the zoom anchor.
		this.scroll.doLayout();
		viewport.doLayout();
		final Dimension after = this.sheet.scaled(image);
		final int left = (int) Math.round(this.sheet.getWidth() / 2.0 + x * after.width - anchor.x);
		final int top = (int) Math.round(this.sheet.getHeight() / 2.0 + y * after.height - anchor.y);
		viewport.setViewPosition(new Point(Math.max(0, Math.min(left, this.sheet.getWidth() - viewport.getWidth())),
				Math.max(0, Math.min(top, this.sheet.getHeight() - viewport.getHeight()))));
	}

	@Override
	public void close() {
		this.cache.values().forEach(Job::cancel);
		this.cache.clear();
		this.workers.purge();
		this.workers.shutdown();
	}

	private final class Sheet extends JComponent {
		private static final long serialVersionUID = 2786805520840650700L;

		private Dimension scaled(final BufferedImage image) {
			final Dimension area = ExamPreview.this.scroll.getViewport().getExtentSize();
			final double fit = Math.max(.05, Math.min((area.width - 24.0) / image.getWidth(), (area.height - 24.0) / image.getHeight()));
			return new Dimension((int) Math.round(image.getWidth() * fit * ExamPreview.this.zoom),
					(int) Math.round(image.getHeight() * fit * ExamPreview.this.zoom));
		}

		@Override
		public Dimension getPreferredSize() {
			final Preview preview = ExamPreview.this.preview();
			if (preview == null || preview.image == null) {
				return new Dimension(360, 360);
			}
			final Dimension scaled = this.scaled(preview.image);
			return new Dimension(scaled.width + 24, scaled.height + 24);
		}

		@Override
		protected void paintComponent(final Graphics graphics) {
			graphics.setColor(new Color(47, 51, 56));
			graphics.fillRect(0, 0, this.getWidth(), this.getHeight());
			final Preview preview = ExamPreview.this.preview();
			if (preview == null || preview.image == null) {
				if (preview != null && preview.error != null) {
					graphics.setColor(Color.WHITE);
					graphics.drawString("Preview unavailable. See the page status for details.", 16, 27);
				}
				return;
			}
			final var g = (Graphics2D) graphics.create();
			try {
				final Dimension scaled = this.scaled(preview.image);
				g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				final BufferedImage detail = ExamPreview.this.cache.get(ExamPreview.this.current).detail;
				final BufferedImage image = ExamPreview.this.zoom > 1 && detail != null ? detail : preview.image;
				g.drawImage(image,
						(this.getWidth() - scaled.width) / 2,
						(this.getHeight() - scaled.height) / 2,
						scaled.width,
						scaled.height,
						null);
				ExamPreview.this.overlay.paint(g,
						new java.awt.Rectangle((this.getWidth() - scaled.width) / 2,
								(this.getHeight() - scaled.height) / 2,
								scaled.width,
								scaled.height));
			} finally {
				g.dispose();
			}
		}
	}
}
