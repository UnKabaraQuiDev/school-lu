package lu.kbra.school_lu.categorizer;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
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
import javax.swing.SwingUtilities;

import org.apache.pdfbox.rendering.ImageType;

import lu.kbra.school_lu.PdfPages;

final class ExamPreview extends JPanel implements AutoCloseable {
    private record Page(Path pdf, int index) {}
    private record Preview(int count, BufferedImage image, String error) {}

    private static final class Job {
        Future<?> future;
        Preview result;
    }

    private final Map<Page, Job> cache = new LinkedHashMap<>(12, .75f, true);
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(3, 3, 0, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(), task -> {
                var thread = new Thread(task, "categorizer-pdf");
                thread.setDaemon(true);
                return thread;
            });
    private final JLabel pageLabel = new JLabel("Select a directory of PDFs");
    private final JButton previous = new JButton("Previous page");
    private final JButton next = new JButton("Next page");
    private final JButton fit = new JButton("Fit page");
    private final JButton zoomIn = new JButton("+");
    private final JButton zoomOut = new JButton("−");
    private final Sheet sheet = new Sheet();
    private final JScrollPane scroll = new JScrollPane(sheet);
    private Page current;
    private double zoom = 1;

    ExamPreview() {
        super(new BorderLayout());
        var toolbar = new JPanel();
        toolbar.add(previous);
        toolbar.add(pageLabel);
        toolbar.add(next);
        toolbar.add(zoomOut);
        toolbar.add(fit);
        toolbar.add(zoomIn);
        add(toolbar, BorderLayout.NORTH);
        add(scroll, BorderLayout.CENTER);
        scroll.getViewport().addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) { sheet.revalidate(); sheet.repaint(); }
        });
        previous.addActionListener(event -> page(-1));
        next.addActionListener(event -> page(1));
        zoomOut.addActionListener(event -> zoom(zoom / 1.25));
        fit.addActionListener(event -> zoom(1));
        zoomIn.addActionListener(event -> zoom(zoom * 1.25));
        update();
    }

    void document(Path pdf, List<Path> neighbors) {
        zoom = 1;
        current = pdf == null ? null : new Page(pdf, 0);
        cache.entrySet().removeIf(entry -> {
            if (entry.getKey().equals(current) || neighbors.contains(entry.getKey().pdf)) {
                return false;
            }
            entry.getValue().future.cancel(false);
            return true;
        });
        workers.purge();
        if (current != null) {
            request(current);
            neighbors.forEach(path -> request(new Page(path, 0)));
        }
        update();
        scroll.getViewport().setViewPosition(new java.awt.Point());
    }

    private void page(int step) {
        current = new Page(current.pdf, current.index + step);
        request(current);
        update();
        scroll.getViewport().setViewPosition(new java.awt.Point());
    }

    private void request(Page page) {
        if (cache.get(page) != null) {
            return;
        }
        var job = new Job();
        cache.put(page, job);
        while (cache.size() > 8) {
            var oldest = cache.entrySet().iterator();
            var evicted = oldest.next().getValue();
            oldest.remove();
            evicted.future.cancel(false);
        }
        workers.purge();
        job.future = workers.submit(() -> {
            Preview preview = render(page);
            SwingUtilities.invokeLater(() -> {
                if (cache.get(page) == job) {
                    job.result = preview;
                    if (page.equals(current)) {
                        update();
                    }
                }
            });
        });
    }

    private static Preview render(Page page) {
        try (var pdf = new PdfPages(page.pdf)) {
            int count = pdf.layout().size();
            return count == 0 ? new Preview(0, null, "The PDF has no pages")
                    : new Preview(count, pdf.render(page.index, 1.5f, ImageType.RGB), null);
        } catch (Exception ex) {
            return new Preview(0, null, "Could not render PDF: " + ex.getMessage());
        }
    }

    private Preview preview() {
        Job job = cache.get(current);
        return job == null ? null : job.result;
    }

    private void update() {
        Preview preview = preview();
        boolean rendered = preview != null && preview.image != null;
        previous.setEnabled(rendered && current.index > 0);
        next.setEnabled(rendered && current.index + 1 < preview.count);
        zoomOut.setEnabled(rendered);
        zoomIn.setEnabled(rendered);
        fit.setEnabled(rendered);
        pageLabel.setText(current == null ? "No PDF selected" : preview == null ? "Loading page…"
                : preview.error != null ? "Preview unavailable"
                : (current.index + 1) + " / " + preview.count);
        pageLabel.setToolTipText(preview == null ? null : preview.error);
        sheet.revalidate();
        sheet.repaint();
    }

    private void zoom(double value) {
        zoom = Math.max(.5, Math.min(4, value));
        sheet.revalidate();
        sheet.repaint();
    }

    @Override public void close() {
        cache.values().forEach(job -> job.future.cancel(false));
        cache.clear();
        workers.purge();
        workers.shutdown();
    }

    private final class Sheet extends JComponent {
        private Dimension scaled(BufferedImage image) {
            Dimension area = scroll.getViewport().getExtentSize();
            double fit = Math.max(.05, Math.min((area.width - 24.0) / image.getWidth(),
                    (area.height - 24.0) / image.getHeight()));
            return new Dimension((int) Math.round(image.getWidth() * fit * zoom),
                    (int) Math.round(image.getHeight() * fit * zoom));
        }

        @Override public Dimension getPreferredSize() {
            Preview preview = preview();
            if (preview == null || preview.image == null) {
                return new Dimension(360, 360);
            }
            Dimension scaled = scaled(preview.image);
            return new Dimension(scaled.width + 24, scaled.height + 24);
        }

        @Override protected void paintComponent(Graphics graphics) {
            graphics.setColor(new Color(47, 51, 56));
            graphics.fillRect(0, 0, getWidth(), getHeight());
            Preview preview = preview();
            if (preview == null || preview.image == null) {
                if (preview != null && preview.error != null) {
                    graphics.setColor(Color.WHITE);
                    graphics.drawString("Preview unavailable. See the page status for details.", 16, 27);
                }
                return;
            }
            var g = (Graphics2D) graphics.create();
            try {
                Dimension scaled = scaled(preview.image);
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(preview.image, (getWidth() - scaled.width) / 2, (getHeight() - scaled.height) / 2,
                        scaled.width, scaled.height, null);
            } finally {
                g.dispose();
            }
        }
    }
}
