package lu.kbra.school_lu.categorizer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import javax.swing.SwingUtilities;

final class OcrBatch {
	record Update(Path file, ExamOcr.Field field, ExamOcr.Result result, String message, boolean finished) {
	}

	private record Request(Path file, ExamOcr.Field field, ExamOcr.Box box) {
	}

	private final SortedList cache;
	private final Consumer<Update> listener;
	private final ArrayDeque<Request> pending = new ArrayDeque<>();
	private final java.util.concurrent.ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
		final var thread = new Thread(task, "categorizer-ocr");
		thread.setDaemon(true);
		return thread;
	});
	private boolean running;
	private int failures;

	OcrBatch(final SortedList cache, final Consumer<Update> listener) {
		this.cache = cache;
		this.listener = listener;
	}

	static String season(final Path file) {
		return ExamImport.namedSeason(ExamImport.words(file.getFileName().toString()));
	}

	static void sort(final List<Path> files, final SortedList cache) {
		record Key(String period, int subtype, String date) {
		}
		final Map<Path, Key> keys = new HashMap<>();
		for (final Path file : files) {
			final var scan = cache.result(file);
			final String date = scan == null ? "" : scan.date();
			final String words = ExamImport.words(file.getFileName().toString());
			final int subtype = switch (ExamImport.subtype(words)) {
			case "REP" -> 1;
			case "AJOU" -> 2;
			default -> 0;
			};
			final String named = ExamImport.namedSeason(words);
			final String period = date.isEmpty() ? "9999" : date.substring(0, 5) + switch (named.isEmpty() ? scan.season() : named) {
			case "JANUARY" -> "01";
			case "SUMMER" -> "05";
			case "SEPTEMBER" -> "09";
			default -> date.substring(5, 7);
			};
			keys.put(file, new Key(period, subtype, date));
		}
		files.sort(Comparator
				.comparing((Path path) -> keys.get(path),
						Comparator.comparing(Key::period).thenComparingInt(Key::subtype).thenComparing(Key::date))
				.thenComparing(Path::toString));
	}

	void start(final List<Path> files) {
		for (final Path file : files) {
			if (cache.result(file) == null)
				pending.add(new Request(file, null, null));
		}
		next();
	}

	void rerun(final Path file, final ExamOcr.Field field, final ExamOcr.Box box) {
		pending.addFirst(new Request(file, field, box));
		// If manual review overtakes the queue, collect the other field first.
		prioritize(file);
		next();
	}

	void prioritize(final Path file) {
		final var automatic = new Request(file, null, null);
		if (pending.remove(automatic))
			pending.addFirst(automatic);
	}

	private void next() {
		if (running || pending.isEmpty() || worker.isShutdown())
			return;
		running = true;
		final Request request = pending.remove();
		worker.execute(() -> {
			try {
				final var scan = ExamOcr.scan(request.file, request.box, season(request.file));
				final var old = cache.result(request.file);
				final var before = old == null ? ExamOcr.Result.EMPTY : old;
				final var result = request.field == null ? scan : before.replace(request.field, scan);
				if (Thread.interrupted())
					return;
				if (result == before) {
					finish(request, null, "No match in selection");
				} else {
					cache.scanned(request.file, result);
					finish(request, result, cache.warning());
				}
			} catch (final InterruptedException ex) {
				Thread.currentThread().interrupt();
			} catch (final ExamOcr.EngineUnavailable ex) {
				SwingUtilities.invokeLater(pending::clear);
				finish(request, null, ex.getMessage());
			} catch (final IOException | RuntimeException ex) {
				finish(request, null, "OCR failed: " + ex.getMessage());
			}
		});
	}

	private void finish(final Request request, final ExamOcr.Result result, final String message) {
		SwingUtilities.invokeLater(() -> {
			if (worker.isShutdown())
				return;
			running = false;
			if (result == null && request.field == null)
				failures++;
			final String progress = pending.isEmpty() ? "OCR complete" : "OCR • " + pending.size() + " left";
			listener.accept(new Update(request.file,
					request.field,
					result,
					message.isEmpty() ? progress + (failures == 0 ? "" : " • " + failures + " failed") : message,
					pending.isEmpty()));
			next();
		});
	}

	void stop() {
		worker.shutdownNow();
	}

	void awaitStop() throws InterruptedException {
		worker.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
	}
}
