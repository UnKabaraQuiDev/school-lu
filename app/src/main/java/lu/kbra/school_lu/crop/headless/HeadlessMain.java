package lu.kbra.school_lu.crop.headless;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;

import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.crop.CropExport;
import lu.kbra.school_lu.crop.CropOptions;

public final class HeadlessMain {
	private HeadlessMain() {
	}

	public static void main(final String[] args) {
		System.setProperty("java.awt.headless", "true");
		if (Arrays.asList(args).contains("--help")) {
			System.out.println("Usage: java -jar school-lu.jar [--exams-dir PATH] [--matcher GLOB] [--workers N]");
			return;
		}
		try {
			if (!HeadlessMain.run(CropOptions.parse(args, true))) {
				System.exit(1);
			}
		} catch (final InterruptedException ex) {
			Thread.currentThread().interrupt();
			System.exit(1);
		} catch (IOException | IllegalArgumentException ex) {
			System.err.println(ex.getMessage());
			System.exit(1);
		}
	}

	private static boolean run(final CropOptions options) throws IOException, InterruptedException {
		final PathMatcher matcher = options.exams().getFileSystem().getPathMatcher("glob:" + options.matcher());
		final boolean absolute = options.matcher().startsWith(options.exams().getRoot().toString());
		final Map<Path, List<Path>> jobs = new LinkedHashMap<>();
		for (final Path pdf : ExamFiles.pdfs(options.exams())) {
			if (HeadlessMain.matches(matcher, pdf, absolute) && Files.isRegularFile(ExamFiles.index(pdf))) {
				final Path output = ExamFiles.output(pdf).toRealPath();
				jobs.computeIfAbsent(output, key -> new ArrayList<>()).add(pdf);
			}
		}
		if (jobs.isEmpty()) {
			System.out.println("No indexed PDFs match " + options.matcher() + " under " + options.exams());
			return true;
		}

		final var pool = Executors.newFixedThreadPool(Math.min(jobs.size(), options.workers()));
		final var completed = new ExecutorCompletionService<Path>(pool);
		int failures = 0;
		try {
			for (final List<Path> aliases : jobs.values()) {
				final Path pdf = aliases.get(0);
				completed.submit(() -> {
					System.out.println("Exporting " + pdf);
					try {
						for (final Path alias : aliases.subList(1, aliases.size())) {
							if (!Files.isSameFile(pdf, alias) && Files.mismatch(pdf, alias) != -1) {
								throw new IOException("Different PDFs share one crop directory: " + pdf + " and " + alias);
							}
						}
						CropExport.save(pdf, ExamFiles.readBoxes(pdf), true, false);
					} catch (final Exception ex) {
						throw new IOException("Export failed for " + pdf, ex);
					}
					return pdf;
				});
			}
			for (int i = 0; i < jobs.size(); i++) {
				try {
					System.out.println("Exported " + completed.take().get());
				} catch (final ExecutionException ex) {
					failures++;
					ex.getCause().printStackTrace(System.err);
				}
			}
		} finally {
			pool.shutdownNow();
		}
		System.out.printf("Export complete. %d succeeded, %d failed.%n", jobs.size() - failures, failures);
		return failures == 0;
	}

	private static boolean matches(final PathMatcher matcher, final Path pdf, final boolean absolute) {
		if (absolute) {
			return matcher.matches(pdf);
		}
		// Like pathlib's relative match, try trailing path components.
		for (int i = pdf.getNameCount() - 1; i >= 0; i--) {
			if (matcher.matches(pdf.subpath(i, pdf.getNameCount()))) {
				return true;
			}
		}
		return false;
	}
}
