package lu.kbra.school_lu.common;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public record ExamName(Session session, String qualifier, String date) {
	private static final String SESSION = "(?<section>[^_/\\\\]+)_(?<subject>[^/\\\\]+?)_(?<year>\\d{4})_(?<season>[A-Z]+)(?<retry>_REP|_AJOU)?";
	private static final String DATED_SESSION = ExamName.SESSION + "(?:_(?<date>[0-9]{4}-[0-9]{2}-[0-9]{2}))?";
	private static final Pattern PREFIX = Pattern.compile(ExamName.DATED_SESSION + "(?=_)", Pattern.CASE_INSENSITIVE);
	private static final Pattern SESSION_PART = Pattern.compile(ExamName.DATED_SESSION + "(?:_(?<part>.+))?", Pattern.CASE_INSENSITIVE);
	public static final String LANGUAGE_CODES = "V[A-Z]{2,}(?:-V[A-Z]{2,})*";
	private static final Pattern SUFFIX = Pattern
			.compile("(?i)(?:_(VD|VF|NONE|" + ExamName.LANGUAGE_CODES + "))?_(DATA|CORRIGE|STATEMENT|ENONCE|ORAL)\\.(pdf|zip)$");
	private static final Pattern ATTACHMENT = Pattern.compile(ExamName.DATED_SESSION + "_(?<name>(?:.+_)?" + ExamName.LANGUAGE_CODES
			+ ")_(?<type>DATA|CORRIGE|STATEMENT|ENONCE|ORAL)\\.(?:pdf|zip)", Pattern.CASE_INSENSITIVE);
	private static final Map<String, String> QUALIFIERS = Map
			.of("STATEMENT", "STATEMENT", "ENONCE", "STATEMENT", "CORRIGE", "SOLUTION", "ORAL", "ORAL", "DATA", "DATA");

	public record Session(String section, String subject, String year, String season, String subtype, String part) {
		public Session {
			if ("JANUARY".equalsIgnoreCase(season)) {
				season = "SUMMER";
			}
		}

		private static final Map<String, Integer> SEASONS = Map.of("SUMMER", 1, "ETE", 1, "SEPT", 2, "SEPTEMBER", 2);
		private static final Map<String, Integer> SUBTYPES = Map.of("NORMAL", 0, "REP", 1, "AJOU", 2);

		public static final Comparator<Session> ORDER = Comparator.comparing(Session::section)
				.thenComparing(Session::subject)
				.thenComparing(Session::year)
				.thenComparingInt(session -> Session.SEASONS.getOrDefault(session.season(), 999))
				.thenComparingInt(session -> Session.SUBTYPES.getOrDefault(session.subtype(), 999))
				.thenComparing(Session::part);

		public String name() {
			final int split = this.part.lastIndexOf('_');
			return split < 0 ? "" : this.part.substring(0, split);
		}

		public String language() {
			return this.part.substring(this.part.lastIndexOf('_') + 1);
		}
	}

	public static String date(final String filename) {
		final var prefix = ExamName.PREFIX.matcher(filename);
		return prefix.lookingAt() && prefix.group("date") != null ? prefix.group("date") : "";
	}

	public static String withDate(final String filename, final String date) {
		final var prefix = ExamName.PREFIX.matcher(filename);
		if (!prefix.lookingAt()) {
			throw new IllegalArgumentException("Unrecognized exam filename.");
		}
		if (!date.isEmpty()) {
			try {
				if (date.length() != 10) {
					throw new IllegalArgumentException("Use YYYY-MM-DD for the exam date.");
				}
				LocalDate.parse(date);
			} catch (final DateTimeParseException ex) {
				throw new IllegalArgumentException("Enter a valid exam date (YYYY-MM-DD).");
			}
		}
		final int start = prefix.group("date") == null ? prefix.end() : prefix.start("date") - 1;
		return filename.substring(0, start) + (date.isEmpty() ? "" : "_" + date) + filename.substring(prefix.end());
	}

	public static String normalizePart(final String name) {
		return name.strip().replaceAll("[_\\s\\p{Z}]+", "-");
	}

	public static String normalizedFilename(final String filename) {
		final var suffix = ExamName.SUFFIX.matcher(filename);
		if (!suffix.find()) {
			return filename;
		}
		final String language = switch (suffix.group(1) == null ? "NONE" : ExamName.upper(suffix.group(1))) {
		case "VD" -> "VGERMAN";
		case "VF" -> "VFRENCH";
		case "NONE" -> "VNONE";
		default -> ExamName.upper(suffix.group(1));
		};
		String prefix = filename.substring(0, suffix.start());
		final var session = ExamName.SESSION_PART.matcher(prefix);
		if (session.matches()) {
			final String part = session.group("part");
			final int end = part == null ? prefix.length() : session.start("part");
			prefix = session.group("section") + "_" + ExamName.normalizePart(session.group("subject"))
					+ prefix.substring(session.end("subject"), end) + (part == null ? "" : ExamName.normalizePart(part));
		}
		final String type = "ENONCE".equalsIgnoreCase(suffix.group(2)) ? "STATEMENT" : ExamName.upper(suffix.group(2));
		return prefix + "_" + language + "_" + type + "." + suffix.group(3);
	}

	public static ExamName exercisePdf(final Path path) {
		if (!path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
			return null;
		}
		final ExamName exam = ExamName.attachment(path);
		return exam != null && ("STATEMENT".equals(exam.qualifier) || "SOLUTION".equals(exam.qualifier)) ? exam : null;
	}

	public static ExamName attachment(final Path path) {
		final var match = ExamName.ATTACHMENT.matcher(ExamName.normalizedFilename(path.getFileName().toString()));
		if (!match.matches()) {
			return null;
		}
		final String retry = match.group("retry");
		final String subtype = "_REP".equals(retry) || "_AJOU".equals(retry) ? retry.substring(1) : "NORMAL";
		final var session = new Session(ExamName.upper(match.group("section")),
				ExamName.upper(match.group("subject")),
				match.group("year"),
				ExamName.upper(match.group("season")),
				subtype,
				ExamName.upper(match.group("name")));
		final String date = match.group("date");
		return new ExamName(session, ExamName.QUALIFIERS.get(ExamName.upper(match.group("type"))), date == null ? "" : date);
	}

	private static String upper(final String value) {
		return value.toUpperCase(Locale.ROOT);
	}

	// Source and SourceExam share the seven-field key, including the language-qualified part.
	private List<String> sourceFields() {
		return List.of(this.session.section(),
				this.session.subject(),
				this.session.year(),
				this.session.season(),
				this.session.subtype(),
				this.session.part(),
				this.qualifier);
	}

	public static String sourceKey(final Path path) {
		if (Files.isSymbolicLink(path)) {
			try {
				final ExamName target = ExamName.attachment(path.toRealPath());
				if (target != null) {
					return String.join(":", target.sourceFields());
				}
				System.err.println("Could not decode symlink target for " + path);
			} catch (final IOException ex) {
				System.err.println("Could not resolve " + path + ": " + ex.getMessage());
			}
		}
		return "";
	}
}
