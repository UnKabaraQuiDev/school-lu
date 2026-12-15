package lu.kbra.school_lu.crop;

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

import lu.kbra.school_lu.common.Box;
import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.PdfPages;
import lu.kbra.school_lu.common.Rect;

/** The EDT owns the caches. Each worker opens and closes its own PDFBox document. */
final class PreviewLoader implements AutoCloseable {
	static final float PREVIEW_SCALE = 1.5f;

	record Preview(List<Box> boxes, List<Rect> pages, Map<Integer, BufferedImage> crops, BufferedImage firstPage, IOException pdfError) {
	}

	private record PageKey(Path pdf, int page, float scale) {
	}

	private static final class Job<T> {
		Future<?> future;
		T value;
		Exception error;
		boolean complete;
	}

	private final ThreadPoolExecutor documents = PreviewLoader.workers(3);
	private final ThreadPoolExecutor pages = PreviewLoader.workers(2);
	private final Map<Path, Job<Preview>> previews = new HashMap<>();
	private final Map<PageKey, Job<BufferedImage>> pageImages = new LinkedHashMap<>(16, .75f, true);
	private final BiConsumer<Path, Exception> documentReady;
	private final Runnable repaint;

	PreviewLoader(final BiConsumer<Path, Exception> documentReady, final Runnable repaint) {
		this.documentReady = documentReady;
		this.repaint = repaint;
	}

	private static ThreadPoolExecutor workers(final int size) {
		return new ThreadPoolExecutor(size, size, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), task -> {
			final Thread thread = new Thread(task, "exam-preview");
			thread.setDaemon(true);
			return thread;
		});
	}

	void prefetch(final List<Path> nearby) {
		this.previews.entrySet().removeIf(entry -> {
			if (nearby.contains(entry.getKey())) {
				return false;
			}
			entry.getValue().future.cancel(false);
			return true;
		});
		this.documents.purge();
		nearby.forEach(this::request);
	}

	Preview get(final Path pdf) {
		final var job = this.previews.get(pdf);
		return job == null ? null : job.value;
	}

	Exception error(final Path pdf) {
		final var job = this.previews.get(pdf);
		return job == null ? null : job.error;
	}

	void invalidate(final Path pdf) {
		final var existing = this.previews.remove(pdf);
		if (existing != null) {
			existing.future.cancel(false);
			this.documents.purge();
			this.request(pdf);
		}
	}

	private void request(final Path pdf) {
		if (this.previews.containsKey(pdf)) {
			return;
		}
		final var job = new Job<Preview>();
		this.previews.put(pdf, job);
		job.future = this.documents.submit(() -> {
			try {
				final var preview = PreviewLoader.load(pdf);
				SwingUtilities.invokeLater(() -> this.finishDocument(pdf, job, preview, null));
			} catch (final Exception ex) {
				SwingUtilities.invokeLater(() -> this.finishDocument(pdf, job, null, ex));
			}
		});
	}

	private void finishDocument(final Path pdf, final Job<Preview> job, final Preview preview, final Exception error) {
		if (this.previews.get(pdf) == job) {
			job.value = preview;
			job.error = error;
			job.complete = true;
			this.documentReady.accept(pdf, error);
		}
	}

	private static Preview load(final Path pdf) throws IOException {
		final var boxes = ExamFiles.readBoxes(pdf);
		final Map<Integer, BufferedImage> crops = new LinkedHashMap<>();
		for (final Box box : boxes) {
			final Path file = ExamFiles.output(pdf).resolve(CropExport.imageName(box.index()));
			if (Files.isRegularFile(file)) {
				try {
					final BufferedImage image = ImageIO.read(file.toFile());
					if (image != null) {
						crops.put(box.index(), image);
					}
				} catch (final IOException ex) {
					System.err.println("Could not read " + file + ": " + ex.getMessage());
				}
			}
		}
		try (var pdfPages = new PdfPages(pdf)) {
			final BufferedImage first = pdfPages.layout().isEmpty() ? null : pdfPages.render(0, PreviewLoader.PREVIEW_SCALE, ImageType.RGB);
			return new Preview(boxes, pdfPages.layout(), Map.copyOf(crops), first, null);
		} catch (final IOException ex) {
			return new Preview(boxes, List.of(), Map.copyOf(crops), null, ex);
		}
	}

	void visible(final Path pdf, final Set<Integer> visible, final float scale) {
		final List<PageKey> wanted = new ArrayList<>();
		if (pdf != null) {
			for (final int page : visible) {
				wanted.add(new PageKey(pdf, page, scale));
			}
		}
		this.pageImages.entrySet().removeIf(entry -> {
			if (entry.getValue().complete || wanted.contains(entry.getKey())) {
				return false;
			}
			// Interrupting a PDFBox render can close the file channel mid-read.
			entry.getValue().future.cancel(false);
			return true;
		});
		this.pages.purge();
		for (final PageKey key : wanted) {
			final Preview preview = this.get(pdf);
			if (this.pageImages.containsKey(key)
					|| key.page == 0 && scale == PreviewLoader.PREVIEW_SCALE && preview != null && preview.firstPage != null) {
				continue;
			}
			final var job = new Job<BufferedImage>();
			this.pageImages.put(key, job);
			job.future = this.pages.submit(() -> this.renderPage(key, job));
		}
		// Keep the most recent offscreen images, plus all currently visible pages.
		int extra = 8;
		final var entries = new ArrayList<>(this.pageImages.keySet());
		for (int i = entries.size() - 1; i >= 0; i--) {
			final PageKey key = entries.get(i);
			if (!wanted.contains(key) && extra-- <= 0) {
				this.pageImages.remove(key);
			}
		}
	}

	private void renderPage(final PageKey key, final Job<BufferedImage> job) {
		try (var pdf = new PdfPages(key.pdf)) {
			final BufferedImage image = pdf.render(key.page, key.scale, ImageType.RGB);
			SwingUtilities.invokeLater(() -> this.finishPage(key, job, image, null));
		} catch (final Exception ex) {
			SwingUtilities.invokeLater(() -> this.finishPage(key, job, null, ex));
		}
	}

	private void finishPage(final PageKey key, final Job<BufferedImage> job, final BufferedImage image, final Exception error) {
		if (this.pageImages.get(key) == job) {
			job.value = image;
			job.error = error;
			job.complete = true;
			this.repaint.run();
		}
	}

	BufferedImage image(final Path pdf, final Preview preview, final int page, final float scale) {
		final var job = this.pageImages.get(new PageKey(pdf, page, scale));
		if (job != null && job.value != null) {
			return job.value;
		}
		final var fallback = this.pageImages.get(new PageKey(pdf, page, PreviewLoader.PREVIEW_SCALE));
		if (fallback != null && fallback.value != null) {
			return fallback.value;
		}
		return page == 0 ? preview.firstPage : null;
	}

	Exception pageError(final Path pdf, final int page, final float scale) {
		final var job = this.pageImages.get(new PageKey(pdf, page, scale));
		return job == null ? null : job.error;
	}

	@Override
	public void close() {
		this.previews.values().forEach(job -> job.future.cancel(false));
		this.pageImages.values().forEach(job -> job.future.cancel(false));
		this.previews.clear();
		this.pageImages.clear();
		this.pages.purge();
		this.documents.purge();
		this.pages.shutdown();
		this.documents.shutdown();
	}
}
