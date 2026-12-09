package lu.kbra.school_lu.swing;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

import org.apache.pdfbox.rendering.ImageType;

import lu.kbra.school_lu.Box;
import lu.kbra.school_lu.CropExport;
import lu.kbra.school_lu.ExamFiles;
import lu.kbra.school_lu.PdfPages;
import lu.kbra.school_lu.Rect;

/** The EDT owns the caches. Each worker opens and closes its own PDFBox document. */
final class PreviewLoader implements AutoCloseable {
    static final float PREVIEW_SCALE = 1.5f;

    record Preview(List<Box> boxes, List<Rect> pages, Map<Integer, BufferedImage> crops,
                   BufferedImage firstPage, IOException pdfError) {}

    private record PageKey(Path pdf, int page, float scale) {}

    private static final class Job<T> {
        Future<?> future;
        T value;
        Exception error;
        boolean complete;
    }

    private final ThreadPoolExecutor documents = workers(3);
    private final ThreadPoolExecutor pages = workers(2);
    private final Map<Path, Job<Preview>> previews = new HashMap<>();
    private final Map<PageKey, Job<BufferedImage>> pageImages = new LinkedHashMap<>(16, .75f, true);
    private final BiConsumer<Path, Exception> documentReady;
    private final Runnable repaint;

    PreviewLoader(BiConsumer<Path, Exception> documentReady, Runnable repaint) {
        this.documentReady = documentReady;
        this.repaint = repaint;
    }

    private static ThreadPoolExecutor workers(int size) {
        return new ThreadPoolExecutor(size, size, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), task -> {
            Thread thread = new Thread(task, "exam-preview");
            thread.setDaemon(true);
            return thread;
        });
    }

    void prefetch(List<Path> nearby) {
        previews.entrySet().removeIf(entry -> {
            if (nearby.contains(entry.getKey())) {
                return false;
            }
            entry.getValue().future.cancel(false);
            return true;
        });
        documents.purge();
        nearby.forEach(this::request);
    }

    Preview get(Path pdf) {
        var job = previews.get(pdf);
        return job == null ? null : job.value;
    }

    Exception error(Path pdf) {
        var job = previews.get(pdf);
        return job == null ? null : job.error;
    }

    void invalidate(Path pdf) {
        var existing = previews.remove(pdf);
        if (existing != null) {
            existing.future.cancel(false);
            documents.purge();
            request(pdf);
        }
    }

    private void request(Path pdf) {
        if (previews.containsKey(pdf)) {
            return;
        }
        var job = new Job<Preview>();
        previews.put(pdf, job);
        job.future = documents.submit(() -> {
            try {
                var preview = load(pdf);
                SwingUtilities.invokeLater(() -> finishDocument(pdf, job, preview, null));
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> finishDocument(pdf, job, null, ex));
            }
        });
    }

    private void finishDocument(Path pdf, Job<Preview> job, Preview preview, Exception error) {
        if (previews.get(pdf) == job) {
            job.value = preview;
            job.error = error;
            job.complete = true;
            documentReady.accept(pdf, error);
        }
    }

    private static Preview load(Path pdf) throws IOException {
        var boxes = ExamFiles.readBoxes(pdf);
        Map<Integer, BufferedImage> crops = new LinkedHashMap<>();
        for (Box box : boxes) {
            Path file = ExamFiles.output(pdf).resolve(CropExport.imageName(box.index()));
            if (Files.isRegularFile(file)) {
                try {
                    BufferedImage image = ImageIO.read(file.toFile());
                    if (image != null) {
                        crops.put(box.index(), image);
                    }
                } catch (IOException ex) {
                    System.err.println("Could not read " + file + ": " + ex.getMessage());
                }
            }
        }
        try (var pdfPages = new PdfPages(pdf)) {
            BufferedImage first = pdfPages.layout().isEmpty() ? null : pdfPages.render(0, PREVIEW_SCALE, ImageType.RGB);
            return new Preview(boxes, pdfPages.layout(), Map.copyOf(crops), first, null);
        } catch (IOException ex) {
            return new Preview(boxes, List.of(), Map.copyOf(crops), null, ex);
        }
    }

    void visible(Path pdf, Set<Integer> visible, float scale) {
        List<PageKey> wanted = new ArrayList<>();
        if (pdf != null) {
            for (int page : visible) {
                wanted.add(new PageKey(pdf, page, scale));
            }
        }
        pageImages.entrySet().removeIf(entry -> {
            if (entry.getValue().complete || wanted.contains(entry.getKey())) {
                return false;
            }
            // Interrupting a PDFBox render can close the file channel mid-read.
            entry.getValue().future.cancel(false);
            return true;
        });
        pages.purge();
        for (PageKey key : wanted) {
            Preview preview = get(pdf);
            if (pageImages.containsKey(key) || key.page == 0 && scale == PREVIEW_SCALE
                    && preview != null && preview.firstPage != null) {
                continue;
            }
            var job = new Job<BufferedImage>();
            pageImages.put(key, job);
            job.future = pages.submit(() -> renderPage(key, job));
        }
        // Keep the most recent offscreen images, plus all currently visible pages.
        int extra = 8;
        var entries = new ArrayList<>(pageImages.keySet());
        for (int i = entries.size() - 1; i >= 0; i--) {
            PageKey key = entries.get(i);
            if (!wanted.contains(key) && extra-- <= 0) {
                pageImages.remove(key);
            }
        }
    }

    private void renderPage(PageKey key, Job<BufferedImage> job) {
        try (var pdf = new PdfPages(key.pdf)) {
            BufferedImage image = pdf.render(key.page, key.scale, ImageType.RGB);
            SwingUtilities.invokeLater(() -> finishPage(key, job, image, null));
        } catch (Exception ex) {
            SwingUtilities.invokeLater(() -> finishPage(key, job, null, ex));
        }
    }

    private void finishPage(PageKey key, Job<BufferedImage> job, BufferedImage image, Exception error) {
        if (pageImages.get(key) == job) {
            job.value = image;
            job.error = error;
            job.complete = true;
            repaint.run();
        }
    }

    BufferedImage image(Path pdf, Preview preview, int page, float scale) {
        var job = pageImages.get(new PageKey(pdf, page, scale));
        if (job != null && job.value != null) {
            return job.value;
        }
        var fallback = pageImages.get(new PageKey(pdf, page, PREVIEW_SCALE));
        if (fallback != null && fallback.value != null) {
            return fallback.value;
        }
        return page == 0 ? preview.firstPage : null;
    }

    Exception pageError(Path pdf, int page, float scale) {
        var job = pageImages.get(new PageKey(pdf, page, scale));
        return job == null ? null : job.error;
    }

    @Override
    public void close() {
        previews.values().forEach(job -> job.future.cancel(false));
        pageImages.values().forEach(job -> job.future.cancel(false));
        previews.clear();
        pageImages.clear();
        pages.purge();
        documents.purge();
        pages.shutdown();
        documents.shutdown();
    }
}
