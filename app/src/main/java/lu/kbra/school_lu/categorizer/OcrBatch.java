package lu.kbra.school_lu.categorizer;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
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

	@FunctionalInterface
	interface Scanner {
		ExamOcr.Result scan(Path file, ExamOcr.Box box, String season) throws IOException, InterruptedException;
	}

	// Only the Swing thread changes the queue and the set of PDFs in flight.
	private final Set<Path> running = new HashSet<>();
	private final int parallelism;
	private final ExecutorService workers;
	private final Scanner scanner;
	private int failures;

	OcrBatch(final SortedList cache, final Consumer<Update> listener) {
		this(cache, listener, OcrBatch.workerCount(Runtime.getRuntime().availableProcessors()), ExamOcr::scan);
	}

	static int workerCount(final int processors) {
		final int defaultCount = Math.min(12, Math.max(1, processors - 2));
		return Math.max(1, Math.min(processors, Integer.getInteger("categorizer.ocr.workers", defaultCount)));
	}

	OcrBatch(final SortedList cache, final Consumer<Update> listener, final int parallelism, final Scanner scanner) {
		this.cache = cache;
		this.listener = listener;
		this.parallelism = parallelism;
		this.scanner = scanner;
		this.workers = Executors.newFixedThreadPool(parallelism, task -> {
			final var thread = new Thread(task, "categorizer-ocr");
			thread.setDaemon(true);
			return thread;
		});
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
			case "SUMMER" -> "05";
			case "SEPTEMBER" -> "09";
			default -> date.substring(5, 7);
			};
			keys.put(file, new Key(period, subtype, date));
		}
		files.sort(Comparator
				.comparing((final Path path) -> keys.get(path),
						Comparator.comparing(Key::period).thenComparingInt(Key::subtype).thenComparing(Key::date))
				.thenComparing(Path::toString));
	}

	// A manual rescan can still be pending for a file with a cached date.
	List<Path> completed(final List<Path> files) {
		final var unfinished = new HashSet<>(this.running);
		for (final var request : this.pending) {
			unfinished.add(request.file);
		}
		return files.stream().filter(file -> !unfinished.contains(file) && this.cache.result(file) != null).toList();
	}

	void start(final List<Path> files) {
		for (final Path file : files) {
			if (this.cache.result(file) == null) {
				this.pending.add(new Request(file, null, null));
			}
		}
		this.next();
	}

	void rerun(final Path file, final ExamOcr.Field field, final ExamOcr.Box box) {
		// Keep only the newest queued selection for this field.
		this.pending.removeIf(request -> request.field == field && request.file.equals(file));
		this.pending.addFirst(new Request(file, field, box));
		// If manual review overtakes the queue, collect the other field first.
		this.prioritize(file);
		this.next();
	}

	void prioritize(final Path file) {
		final var automatic = new Request(file, null, null);
		if (this.pending.remove(automatic)) {
			this.pending.addFirst(automatic);
		}
	}

	private void next() {
		if (this.workers.isShutdown()) {
			return;
		}
		// Keep waiting work here so selections and manual rescans can jump the queue.
		final var requests = this.pending.iterator();
		while (this.running.size() < this.parallelism && requests.hasNext()) {
			final Request request = requests.next();
			if (!this.running.add(request.file)) {
				continue;
			}
			requests.remove();
			this.workers.execute(() -> this.scan(request));
		}
	}

	private void scan(final Request request) {
		try {
			final var scan = this.scanner.scan(request.file, request.box, OcrBatch.season(request.file));
			final var old = this.cache.result(request.file);
			final var before = old == null ? ExamOcr.Result.EMPTY : old;
			final var result = request.field == null ? scan : before.replace(request.field, scan);
			if (Thread.interrupted()) {
				return;
			}
			if (result == before) {
				this.finish(request, null, "No match in selection");
			} else {
				this.cache.scanned(request.file, result);
				this.finish(request, result, this.cache.warning());
			}
		} catch (final InterruptedException ex) {
			Thread.currentThread().interrupt();
		} catch (final ExamOcr.EngineUnavailable ex) {
			SwingUtilities.invokeLater(this.pending::clear);
			this.finish(request, null, ex.getMessage());
		} catch (final IOException | RuntimeException ex) {
			this.finish(request, null, "OCR failed: " + ex.getMessage());
		}
	}

	private void finish(final Request request, final ExamOcr.Result result, final String message) {
		SwingUtilities.invokeLater(() -> {
			if (this.workers.isShutdown()) {
				return;
			}
			this.running.remove(request.file);
			if (result == null && request.field == null) {
				this.failures++;
			}
			final int remaining = this.pending.size() + this.running.size();
			final String progress = remaining == 0 ? "OCR complete" : "OCR • " + remaining + " left";
			this.listener.accept(new Update(request.file,
					request.field,
					result,
					message.isEmpty() ? progress + (this.failures == 0 ? "" : " • " + this.failures + " failed") : message,
					remaining == 0));
			this.next();
		});
	}

	void stop() {
		this.workers.shutdownNow();
	}

	void awaitStop() throws InterruptedException {
		this.workers.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
	}
}
