package lu.kbra.school_lu.validate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import lu.kbra.school_lu.common.ExamDates;
import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.MaintenanceOptions;
import lu.kbra.school_lu.common.Repository;

public final class ValidateExamsMain {
	private ValidateExamsMain() {
	}

	private record Entry(Path path, ExamName exam, String part, String language) {
		static Entry read(final Path path) {
			final ExamName exam = ExamName.attachment(path);
			if (exam == null) {
				return null;
			}
			final String language = exam.session().language();
			// The importer supplies VNONE for legacy names. Validation requires an explicit code.
			final String name = path.getFileName().toString().toUpperCase(Locale.ROOT);
			if (!name.substring(0, name.lastIndexOf('_')).endsWith("_" + language)) {
				return null;
			}
			return new Entry(path, exam, exam.session().name(), language);
		}

		boolean attachment() {
			return this.path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip") || "DATA".equals(this.exam.qualifier());
		}

		String describe(final Path root) {
			return root.relativize(this.path) + " [" + this.language + "]";
		}
	}

	public static void main(final String[] args) throws IOException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: ValidateExamsMain [--exams-dir PATH | --repo-root PATH]");
			return;
		}
		final Path root = args.length > 0 && "--repo-root".equals(args[0]) ? Repository.fromArgs(args).exams()
				: MaintenanceOptions.parse(args, false).exams();
		final List<String> errors = ValidateExamsMain.validate(root);
		errors.forEach(System.err::println);
		System.out.printf("Exam validation finished with %d error(s).%n", errors.size());
		if (!errors.isEmpty()) {
			System.exit(1);
		}
	}

	static List<String> validate(final Path exams) throws IOException {
		final Path root = exams.toAbsolutePath().normalize();
		final List<String> errors = new ArrayList<>(ExamDates.read(root).conflicts());
		final Map<List<String>, List<Entry>> sessions = new LinkedHashMap<>();
		try (var paths = Files.walk(root)) {
			for (final Path path : paths.filter(ValidateExamsMain::isExam).sorted().toList()) {
				final Entry file = Entry.read(path);
				if (file == null) {
					errors.add("Invalid exam filename or missing language: " + root.relativize(path));
				} else if (!file.exam.date().isEmpty()) {
					errors.add("Date in exam filename: " + root.relativize(path));
				}
				if (Files.isSymbolicLink(path)) {
					try {
						final Path target = path.getParent().resolve(Files.readSymbolicLink(path)).normalize();
						if (!Files.isRegularFile(path)) {
							errors.add("Broken link: " + root.relativize(path) + " -> " + root.relativize(target));
							continue;
						}
						final Entry parent = Entry.read(target);
						if (parent == null) {
							errors.add("Invalid link target: " + root.relativize(path) + " -> " + target);
						} else if (file != null && !file.language.equals(parent.language)) {
							errors.add("Link language mismatch: " + file.describe(root) + " -> " + parent.describe(root));
						}
					} catch (final IOException ex) {
						errors.add("Cannot read link " + path + ": " + ex.getMessage());
						continue;
					}
				}
				if (file == null) {
					continue;
				}
				final var s = file.exam.session();
				sessions.computeIfAbsent(List.of(s.section(), s.subject(), s.year(), s.season(), s.subtype()), ignored -> new ArrayList<>())
						.add(file);
			}
		}
		for (final List<Entry> session : sessions.values()) {
			final var pdfs = session.stream().filter(e -> !e.attachment()).toList();
			for (final Entry file : session) {
				if (!file.attachment() && "STATEMENT".equals(file.exam.qualifier())) {
					continue;
				}
				final var matches = ValidateExamsMain.associatedPdfs(file, pdfs);
				if (matches.isEmpty()) {
					if (file.attachment()) {
						errors.add("No associated PDF: " + file.describe(root));
					}
				} else if (matches.stream().noneMatch(pdf -> pdf.language.equals(file.language))) {
					errors.add("Attachment language mismatch: " + file.describe(root) + " -> "
							+ matches.stream().map(pdf -> pdf.describe(root)).collect(Collectors.joining(", ")));
				}
			}
		}
		return errors;
	}

	private static boolean isExam(final Path path) {
		final String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
		return name.endsWith(".pdf") || name.endsWith(".zip");
	}

	private static List<Entry> associatedPdfs(final Entry file, final List<Entry> pdfs) {
		// Named supplements (e.g. FUNCTIONS) can accompany an unnamed statement.
		var candidates = pdfs.stream().filter(p -> p.part.equals(file.part)).toList();
		if (candidates.isEmpty() && file.attachment()) {
			candidates = pdfs.stream().filter(p -> p.part.isEmpty()).toList();
		}
		final var statements = candidates.stream().filter(p -> "STATEMENT".equals(p.exam.qualifier())).toList();
		if (!statements.isEmpty() || !file.attachment()) {
			candidates = statements;
		}
		// Extracted archives may contain a second copy in a subdirectory.
		final var local = candidates.stream().filter(p -> p.path.getParent().equals(file.path.getParent())).toList();
		return local.isEmpty() ? candidates : local;
	}
}
