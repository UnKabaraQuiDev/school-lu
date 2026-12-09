package lu.kbra.school_lu.common;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public record ExamName(Session session, String name, String qualifier) {
	private static final String SESSION = "(?<prefix>.+?)_(?<year>\\d{4})_(?<season>[A-Z]+)(?<retry>_REP|_AJOU)?";
	private static final Pattern ATTACHMENT = Pattern
			.compile(SESSION + "(?:_(?<name>.+?))?_(?<type>DATA|CORRIGE|ENONCE|ORAL)\\.(?:pdf|zip)", Pattern.CASE_INSENSITIVE);
	private static final Pattern EXERCISE_PDF = Pattern.compile(SESSION + "_(?<type>ENONCE|CORRIGE)\\.pdf", Pattern.CASE_INSENSITIVE);
	private static final Map<String, String> QUALIFIERS = Map
			.of("ENONCE", "STATEMENT", "CORRIGE", "SOLUTION", "ORAL", "ORAL", "DATA", "DATA");

	public record Session(String section, String subject, String year, String season, String subtype) {
		private static final Map<String, Integer> SEASONS = Map.of("SUMMER", 0, "SEPT", 1, "SEPTEMBER", 1);
		private static final Map<String, Integer> SUBTYPES = Map.of("NORMAL", 0, "REP", 1, "AJOU", 2);

		public static final Comparator<Session> ORDER = Comparator.comparing(Session::section)
				.thenComparing(Session::subject)
				.thenComparing(Session::year)
				.thenComparingInt(session -> SEASONS.getOrDefault(session.season(), 999))
				.thenComparingInt(session -> SUBTYPES.getOrDefault(session.subtype(), 999));
	}

	public static ExamName attachment(Path path) {
		return parse(path, ATTACHMENT, true);
	}

	public static ExamName exercisePdf(Path path) {
		return parse(path, EXERCISE_PDF, false);
	}

	private static ExamName parse(Path path, Pattern pattern, boolean named) {
		var match = pattern.matcher(path.getFileName().toString());
		if (!match.matches()) {
			return null;
		}
		String prefix = match.group("prefix");
		int split = prefix.indexOf('_');
		if (split <= 0 || split == prefix.length() - 1) {
			return null;
		}
		String retry = match.group("retry");
		String subtype = "_REP".equals(retry) || "_AJOU".equals(retry) ? retry.substring(1) : "NORMAL";
		var session = new Session(upper(prefix.substring(0, split)),
				upper(prefix.substring(split + 1)),
				match.group("year"),
				upper(match.group("season")),
				subtype);
		String name = named ? match.group("name") : null;
		return new ExamName(session, name == null ? "" : upper(name), QUALIFIERS.get(upper(match.group("type"))));
	}

	private static String upper(String value) {
		return value.toUpperCase(Locale.ROOT);
	}

	public List<String> fields() {
		return List.of(session.section(), session.subject(), session.year(), session.season(), session.subtype(), name, qualifier);
	}

	public static String sourceKey(Path path) {
		if (Files.isSymbolicLink(path)) {
			try {
				ExamName target = attachment(path.toRealPath());
				if (target != null) {
					return String.join(":", target.fields());
				}
				System.err.println("Could not decode symlink target for " + path);
			} catch (IOException ex) {
				System.err.println("Could not resolve " + path + ": " + ex.getMessage());
			}
		}
		return "";
	}
}
