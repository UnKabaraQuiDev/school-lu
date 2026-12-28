package lu.kbra.school_lu.generator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.regex.Pattern;

import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.ExamName.Session;
import lu.kbra.school_lu.common.IndexCsv;

final class PageHtml {
	private static final Pattern CODE = Pattern.compile("[\\p{L}0-9_-]+");
	private static final Pattern LANGUAGE = Pattern.compile(ExamName.LANGUAGE_CODES);

	private static final Map<String, String> FLAGS = Map.of("ENGLISH",
			"🇬🇧",
			"FRENCH",
			"🇫🇷",
			"GERMAN",
			"🇩🇪",
			"SPANISH",
			"🇪🇸",
			"ITALIAN",
			"🇮🇹",
			"CHINESE",
			"🇨🇳",
			"GREEK",
			"🇬🇷",
			"LATIN",
			"🇻🇦",
			"LUXEMBOURGISH",
			"🇱🇺",
			"PORTUGUESE",
			"🇵🇹");

	enum Document {
		STATEMENT,
		SOLUTION,
		DATA,
		ORAL;

		String key() {
			return this.name().toLowerCase(Locale.ROOT);
		}

		String button(final String url) {
			return """
					<a href="/data/%s" target="_blank" rel="noopener" data-i18n="%s" class="document-link">%s</a>
					""".formatted(PageHtml.escape(url), this.key(), this.name().charAt(0) + this.key().substring(1));
		}
	}

	private PageHtml() {
	}

	static String template(final Path root, final String name, final String... required) throws IOException {
		final Path file = root.resolve(name + ".template.html");
		final String text = Files.readString(file).replace("\r\n", "\n");
		for (final String key : required) {
			if (!text.contains("{{" + key + "}}")) {
				throw new IOException(file + " is missing {{" + key + "}}");
			}
		}
		return text;
	}

	static CSVParser read(final Path file, final String... columns) throws IOException {
		final var csv = IndexCsv.read(file);
		final var required = new java.util.ArrayList<>(List.of("Section", "Subject", "Year", "Season", "Subtype", "Name", "Qualifier"));
		required.addAll(List.of(columns));
		required.removeAll(csv.getHeaderNames());
		if (!required.isEmpty()) {
			csv.close();
			throw new IOException(file + " is missing columns " + required);
		}
		return csv;
	}

	static Session session(final CSVRecord row) {
		// Exercise rows and older exam indexes already contain the language in Name.
		String part = row.get("Name").strip();
		if (row.isMapped("Language")) {
			final String language = row.get("Language").strip();
			if (!PageHtml.LANGUAGE.matcher(language).matches()) {
				throw new IllegalArgumentException("Invalid language in row " + row.getRecordNumber());
			}
			part = part.isEmpty() ? language : part + "_" + language;
		}
		final Session s = new Session(row.get("Section")
				.strip(), row.get("Subject").strip(), row.get("Year").strip(), row.get("Season").strip(), row.get("Subtype").strip(), part);
		PageHtml.check(s);
		return s;
	}

	static void check(final Session s) {
		for (final String code : List.of(s.section(), s.subject(), s.year(), s.season(), s.subtype(), s.part())) {
			if (!PageHtml.CODE.matcher(code).matches()) {
				throw new IllegalArgumentException("Invalid exam path component '" + code + "' in " + s);
			}
		}
		if (!PageHtml.LANGUAGE.matcher(s.language()).matches()) {
			throw new IllegalArgumentException("Missing language in " + s);
		}
	}

	static String languageFlags(final String codes) {
		final StringJoiner result = new StringJoiner(" ");
		for (final String code : codes.split("-")) {
			final String name = code.substring(1);
			final String flag = PageHtml.FLAGS.get(name);
			if (flag == null) {
				result.add(PageHtml.escape(name));
			} else {
				final String label = name.charAt(0) + name.substring(1).toLowerCase(Locale.ROOT);
				result.add("<span role=\"img\" title=\"%1$s\" aria-label=\"%1$s\">%2$s</span>".formatted(label, flag));
			}
		}
		return result.toString();
	}

	static String slug(final Session s) {
		return s.season() + "_" + s.subtype() + "_" + s.part();
	}

	static Path detail(final Path root, final Session s) {
		return root.resolve(s.section()).resolve(s.subject()).resolve(s.year()).resolve(PageHtml.slug(s)).resolve("index.html");
	}

	static String escape(final String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#x27;");
	}
}
