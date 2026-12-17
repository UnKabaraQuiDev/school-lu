package lu.kbra.school_lu.generator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

import lu.kbra.school_lu.common.FileUpdates;

public final class FillExamsMain {
	enum Scope {
		FULL,
		EXAM,
		ALL,
		COVERAGE,
		CALENDAR,
		INDEX,
		SECTIONS,
		SUBJECTS,
		YEARS
	}

	private FillExamsMain() {
	}

	public static void main(String[] args) throws IOException {
		run(Scope.FULL, args);
	}

	// Each profile also works as the entry point of the packaged JAR.
	public static class Exam {
		public static void main(String[] args) throws IOException {
			run(Scope.EXAM, args);
		}
	}

	public static class Calendar {
		public static void main(String[] args) throws IOException {
			run(Scope.CALENDAR, args);
		}
	}

	public static class Coverage {
		public static void main(String[] args) throws IOException {
			run(Scope.COVERAGE, args);
		}
	}

	public static class All {
		public static void main(String[] args) throws IOException {
			run(Scope.ALL, args);
		}
	}

	public static class Index {
		public static void main(String[] args) throws IOException {
			run(Scope.INDEX, args);
		}
	}

	public static class Sections {
		public static void main(String[] args) throws IOException {
			run(Scope.SECTIONS, args);
		}
	}

	public static class Subjects {
		public static void main(String[] args) throws IOException {
			run(Scope.SUBJECTS, args);
		}
	}

	public static class Years {
		public static void main(String[] args) throws IOException {
			run(Scope.YEARS, args);
		}
	}

	private static void run(Scope scope, String[] args) throws IOException {
		Path pages = null;
		Path data = null;
		for (int i = 0; i < args.length; i++) {
			switch (args[i]) {
			case "--help", "-h" -> {
				System.out.println("Usage: FillExamsMain [--pages-root PATH] [--repo-root PATH]");
				return;
			}
			case "--pages-root", "--repo-root" -> {
				String option = args[i];
				if (++i == args.length) {
					throw new IllegalArgumentException("Expected a path after " + option);
				}
				if (option.equals("--pages-root")) {
					pages = Path.of(args[i]);
				} else {
					data = Path.of(args[i]);
				}
			}
			default -> throw new IllegalArgumentException("Unknown option " + args[i]);
			}
		}
		if (pages == null) {
			pages = locatePages();
		}
		if (data == null) {
			data = Files.isDirectory(pages.resolve("data/exams")) ? pages.resolve("data") : pages.toRealPath().getParent();
		}
		generate(pages, data, scope);
	}

	private static Path locatePages() {
		for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
			if (Files.isDirectory(dir.resolve("exam-db"))) {
				return dir;
			}
			if (Files.isDirectory(dir.resolve("pages/exam-db"))) {
				return dir.resolve("pages");
			}
		}
		throw new IllegalArgumentException("Cannot find exam-db. Use --pages-root PATH.");
	}

	static void generate(Path pages, Path data, Scope scope) throws IOException {
		Path root = pages.toRealPath().resolve("exam-db");
		Path exams = data.resolve("exams");
		Map<Path, String> output = new LinkedHashMap<>();
		// Render first so invalid CSV or templates cannot wipe the previous site.
		var listings = new ListingPages(root, scope, output);
		Path db = exams.resolve("db.csv");
		if (scope != Scope.EXAM || Files.isRegularFile(db)) {
			listings.load(db);
		}
		if (scope == Scope.FULL || scope == Scope.EXAM) {
			new ExercisePages(root).render(exams.resolve("exercises.csv"), output, listings.calendar);
		}
		if (scope != Scope.EXAM) {
			listings.render();
		}
		for (Path file : output.keySet()) {
			for (Path path = file; path != null && path.startsWith(root); path = path.getParent()) {
				if (Files.isSymbolicLink(path)) {
					throw new IOException("Refusing to write through symlink " + path);
				}
			}
		}
		int changed = 0;
		for (var page : output.entrySet()) {
			Path file = page.getKey();
			if (Files.exists(file) && Files.readString(file).equals(page.getValue())) {
				continue;
			}
			Files.createDirectories(file.getParent());
			Path temp = java.io.File.createTempFile(".page-", ".tmp", file.getParent().toFile()).toPath();
			try {
				Files.writeString(temp, page.getValue());
				FileUpdates.replace(temp, file);
			} finally {
				Files.deleteIfExists(temp);
			}
			changed++;
		}
		int removed = 0;
		if (scope == Scope.FULL) {
			try (var files = Files.walk(root)) {
				for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
					if (file.getFileName().toString().equals("index.html") && !output.containsKey(file) && Files.isRegularFile(file)
							&& !Files.isSymbolicLink(file)) {
						Files.delete(file);
						removed++;
						removeEmptyParents(file.getParent(), root);
					}
				}
			}
		}
		System.out.printf("Rendered %d pages, wrote %d, removed %d stale pages.%n", output.size(), changed, removed);
	}

	private static void removeEmptyParents(Path directory, Path root) throws IOException {
		while (!directory.equals(root)) {
			try (var children = Files.list(directory)) {
				if (children.findAny().isPresent()) {
					return;
				}
			}
			Files.delete(directory);
			directory = directory.getParent();
		}
	}
}
