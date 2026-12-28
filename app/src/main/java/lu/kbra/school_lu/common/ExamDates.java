package lu.kbra.school_lu.common;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Explicit document dates and dates shared by attachments of the same exam part. */
public final class ExamDates {
	public static final String FILE = "dates.csv";
	private static final List<String> HEADER = List.of("Document", "Date");
	private final Path root;
	private final Map<String, String> dates = new TreeMap<>();
	private final Map<Group, Set<String>> shared = new LinkedHashMap<>();

	private record Group(
			String section,
			String subject,
			String year,
			String season,
			String subtype,
			String name,
			String language,
			boolean oral) {
		static Group of(final ExamName exam) {
			final var session = exam.session();
			final String season = switch (session.season()) {
			case "ETE" -> "SUMMER";
			case "SEPT" -> "SEPTEMBER";
			default -> session.season();
			};
			return new Group(session.section(),
					session.subject(),
					session.year(),
					season,
					session.subtype(),
					session.name(),
					session.language(),
					"ORAL".equals(exam.qualifier()));
		}
	}

	private ExamDates(final Path root) {
		this.root = root.toAbsolutePath().normalize();
	}

	public static ExamDates read(final Path root) throws IOException {
		final var result = new ExamDates(root);
		final Path file = result.root.resolve(ExamDates.FILE);
		if (Files.exists(file)) {
			try (var csv = IndexCsv.read(file)) {
				if (!csv.getHeaderNames().equals(ExamDates.HEADER)) {
					throw new IOException("Invalid exam date metadata header: " + file);
				}
				for (final var row : csv) {
					final String document = row.get("Document");
					final String date = row.get("Date");
					if (date.isBlank() || !result.key(result.root.resolve(document)).equals(document)) {
						throw new IOException("Invalid exam date metadata row " + row.getRecordNumber());
					}
					ExamDates.validate(date);
					final String previous = result.dates.putIfAbsent(document, date);
					if (previous != null && !previous.equals(date)) {
						throw new IOException("Conflicting dates for document " + document + ": " + previous + ", " + date);
					}
				}
			}
		}
		result.rebuild();
		return result;
	}

	public static void validate(final String date) {
		if (date.isEmpty()) {
			return;
		}
		if (date.length() != 10) {
			throw new IllegalArgumentException("Enter a valid exam date (YYYY-MM-DD).");
		}
		try {
			LocalDate.parse(date);
		} catch (final DateTimeParseException ex) {
			throw new IllegalArgumentException("Enter a valid exam date (YYYY-MM-DD).");
		}
	}

	private String key(final Path file) {
		final Path absolute = file.toAbsolutePath().normalize();
		if (!absolute.startsWith(this.root) || absolute.equals(this.root)) {
			throw new IllegalArgumentException("Document is outside exams: " + file);
		}
		return this.root.relativize(absolute).toString().replace(java.io.File.separatorChar, '/');
	}

	private void rebuild() {
		this.shared.clear();
		this.dates.forEach((name, date) -> {
			final ExamName exam = ExamName.attachment(Path.of(name));
			if (exam != null) {
				this.shared.computeIfAbsent(Group.of(exam), ignored -> new TreeSet<>()).add(date);
			}
		});
	}

	public synchronized String explicit(final Path file) {
		return this.dates.getOrDefault(this.key(file), "");
	}

	public synchronized String date(final Path file) {
		final String explicit = this.explicit(file);
		if (!explicit.isEmpty()) {
			return explicit;
		}
		final ExamName exam = ExamName.attachment(file);
		if (exam == null) {
			return "";
		}
		final Set<String> values = this.shared.getOrDefault(Group.of(exam), Set.of());
		return values.size() == 1 ? values.iterator().next() : "";
	}

	public synchronized List<String> conflicts() {
		final List<String> errors = new ArrayList<>();
		this.shared.forEach((group, values) -> {
			if (values.size() > 1) {
				final List<String> documents = this.dates.entrySet().stream().filter(entry -> {
					final ExamName exam = ExamName.attachment(Path.of(entry.getKey()));
					return exam != null && Group.of(exam).equals(group);
				}).map(entry -> entry.getKey() + " = " + entry.getValue()).toList();
				errors.add("Conflicting exam dates: " + String.join(", ", documents));
			}
		});
		return errors;
	}

	public synchronized void set(final Path file, final String date) throws IOException {
		this.setAll(Map.of(file, date));
	}

	public synchronized void setAll(final Map<Path, String> changes) throws IOException {
		final Map<String, String> next = new TreeMap<>(this.dates);
		changes.forEach((file, date) -> {
			ExamDates.validate(date);
			final String name = this.key(file);
			if (date.isEmpty()) {
				next.remove(name);
			} else {
				next.put(name, date);
			}
		});
		this.save(next);
	}

	public synchronized void renamed(final Path old, final Path target) throws IOException {
		final Map<String, String> next = new TreeMap<>(this.dates);
		final String date = next.remove(this.key(old));
		if (date != null) {
			final String previous = next.putIfAbsent(this.key(target), date);
			if (previous != null && !previous.equals(date)) {
				throw new IOException("Conflicting metadata at rename destination " + target);
			}
		}
		this.save(next);
	}

	private void save(final Map<String, String> next) throws IOException {
		if (next.equals(this.dates)) {
			return;
		}
		IndexCsv.write(this.root.resolve(ExamDates.FILE),
				ExamDates.HEADER,
				next.entrySet().stream().map(entry -> List.of(entry.getKey(), entry.getValue())).toList(),
				"\n",
				false);
		this.dates.clear();
		this.dates.putAll(next);
		this.rebuild();
	}
}
