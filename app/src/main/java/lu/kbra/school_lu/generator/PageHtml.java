package lu.kbra.school_lu.generator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.ExamName.Session;
import lu.kbra.school_lu.common.IndexCsv;

final class PageHtml {
	private static final Pattern CODE = Pattern.compile("[\\p{L}0-9_-]+");
	private static final Pattern LANGUAGE = Pattern.compile(ExamName.LANGUAGE_CODES);

	enum Document {
		STATEMENT("Mission", "blue"),
		SOLUTION("Solution", "green"),
		DATA("Data", "purple"),
		ORAL("Oral", "cyan");

		private final String label;
		private final String color;

		Document(String label, String color) {
			this.label = label;
			this.color = color;
		}

		String button(String url, boolean compact, boolean showLabel) {
			String format = compact ? """

					<a href="/data/%1$s"
					   target="_blank"
					   rel="noopener"
					   data-i18n="%2$s"
					   class="inline-block px-3 py-1.5 rounded-md bg-%3$s-100 text-%3$s-700 hover:bg-%3$s-200 transition">
					</a>
					""" : """

					<a
					    href="/data/%1$s"
					    target="_blank"
					    rel="noopener"
					    data-i18n="%2$s"
					    class="inline-block px-3 py-1.5 rounded-md bg-%3$s-100 text-%3$s-700 hover:bg-%3$s-200 transition"
					>%4$s</a>
					""";
			return format.formatted(escape(url), label.toLowerCase(Locale.ROOT), color, showLabel ? label : "");
		}
	}

	private PageHtml() {
	}

	static String template(Path root, String name, String... required) throws IOException {
		Path file = root.resolve(name + ".template.html");
		String text = Files.readString(file).replace("\r\n", "\n");
		for (String key : required) {
			if (!text.contains("{{" + key + "}}")) {
				throw new IOException(file + " is missing {{" + key + "}}");
			}
		}
		return text;
	}

	static CSVParser read(Path file, String... columns) throws IOException {
		var csv = IndexCsv.read(file);
		var required = new java.util.ArrayList<>(List.of("Section", "Subject", "Year", "Season", "Subtype", "Name", "Qualifier"));
		required.addAll(List.of(columns));
		required.removeAll(csv.getHeaderNames());
		if (!required.isEmpty()) {
			csv.close();
			throw new IOException(file + " is missing columns " + required);
		}
		return csv;
	}

	static Session session(CSVRecord row) {
		Session s = new Session(row.get("Section").strip(),
				row.get("Subject").strip(),
				row.get("Year").strip(),
				row.get("Season").strip(),
				row.get("Subtype").strip(),
				row.get("Name").strip());
		check(s);
		return s;
	}

	static void check(Session s) {
		for (String code : List.of(s.section(), s.subject(), s.year(), s.season(), s.subtype(), s.part())) {
			if (!CODE.matcher(code).matches()) {
				throw new IllegalArgumentException("Invalid exam path component '" + code + "' in " + s);
			}
		}
		if (!LANGUAGE.matcher(language(s)).matches()) {
			throw new IllegalArgumentException("Missing language in " + s);
		}
	}

	static String language(Session s) {
		return s.part().substring(s.part().lastIndexOf('_') + 1);
	}

	static String slug(Session s) {
		return s.season() + "_" + s.subtype() + "_" + s.part();
	}

	static Path detail(Path root, Session s) {
		return root.resolve(s.section()).resolve(s.subject()).resolve(s.year()).resolve(slug(s)).resolve("index.html");
	}

	static String escape(String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#x27;");
	}
}
