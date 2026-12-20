package lu.kbra.school_lu.generator;

import static lu.kbra.school_lu.generator.PageHtml.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import lu.kbra.school_lu.common.ExamName.Session;
import lu.kbra.school_lu.generator.FillExamsMain.Scope;

final class ListingPages {
	private final Path root;
	private final Scope scope;
	private final Map<Path, String> output;
	final Map<Session, Map<Document, List<String>>> exams = new LinkedHashMap<>();

	ListingPages(Path root, Scope scope, Map<Path, String> output) {
		this.root = root;
		this.scope = scope;
		this.output = output;
	}

	private boolean includes(Scope page) {
		return scope == Scope.FULL || scope == page;
	}

	final Map<Session, Set<String>> sources = new LinkedHashMap<>();
	final CalendarPages calendar = new CalendarPages();
	private final Map<String, Set<String>> sections = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

	void load(Path file) throws IOException {
		try (var csv = read(file, "Attachement")) {
			for (var row : csv) {
				Session s = session(row);
				if (row.isSet("Date"))
					calendar.add(s, row.get("Date").strip());
				sections.computeIfAbsent(s.section(), k -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)).add(s.subject());
				var attachments = exams.computeIfAbsent(s, k -> new EnumMap<>(Document.class));
				String url = row.get("Attachement").strip();
				if (!url.isEmpty()) {
					var type = Document.valueOf(row.get("Qualifier").strip().toUpperCase(Locale.ROOT));
					attachments.computeIfAbsent(type, k -> new ArrayList<>()).add(url);
					if (row.isSet("Source") && !row.get("Source").isBlank()) {
						sources.computeIfAbsent(s, k -> new TreeSet<>()).add(row.get("Source").strip());
					}
				}
			}
		}

	}

	void render() throws IOException {
		if (includes(Scope.CALENDAR)) {
			calendar.render(root, sections.keySet(), output);
		}
		if (includes(Scope.COVERAGE)) {
			new CoveragePages(root).render(exams, output);
		}
		if (includes(Scope.INDEX)) {
			output.put(root.resolve("index.html"), template(root, "index", "TABLE").replace("{{TABLE}}", sectionIndex(sections.keySet())));
		}
		if (includes(Scope.SECTIONS)) {
			String page = template(root, "section", "TABLE");
			sections.forEach((section, subjects) -> output.put(root.resolve(section).resolve("index.html"),
					page.replace("{{SECTION}}", section)
							.replace("{{TABLE}}", CALENDAR_LINK + navigation("subject.code", "Subject", subjects))));
		}
		if (includes(Scope.ALL)) {
			output.put(root.resolve("all/index.html"),
					template(root, "all/index", "TABLE").replace("{{TABLE}}", listing(Scope.ALL, exams.keySet())));
		}
		if (includes(Scope.SUBJECTS)) {
			grouped(Scope.SUBJECTS, template(root, "subject", "TABLE"));
		}
		if (includes(Scope.YEARS)) {
			grouped(Scope.YEARS, template(root, "year", "TABLE"));
		}
	}

	private void grouped(Scope level, String page) {
		Map<Path, List<Session>> groups = new LinkedHashMap<>();
		for (Session s : exams.keySet()) {
			Path dir = root.resolve(s.section()).resolve(s.subject());
			if (level == Scope.YEARS) {
				dir = dir.resolve(s.year());
			}
			groups.computeIfAbsent(dir, k -> new ArrayList<>()).add(s);
		}
		groups.forEach((dir, group) -> {
			Session s = group.get(0);
			output.put(dir.resolve("index.html"),
					page.replace("{{SECTION}}", s.section())
							.replace("{{SUBJECT}}", s.subject())
							.replace("{{YEAR}}", s.year())
							.replace("{{TABLE}}", listing(level, group)));
		});
	}

	private static String table(String headers, String rows) {
		return """

				<div class="panel overflow-hidden">

				    <div class="overflow-x-auto">

				        <table class="w-full text-left">

				            <thead>
				                <tr class="border-b bg-gray-50">

				%s

				                </tr>
				            </thead>

				            <tbody>
				                %s
				            </tbody>

				        </table>

				    </div>

				</div>
				""".formatted(headers, rows);
	}

	private static final String CALENDAR_LINK = """
			<a class="document-link" data-i18n="calendar" href="calendar/">Exam calendar</a>
			""";

	private static String sectionIndex(Set<String> sections) {
		List<String> classic = new ArrayList<>();
		List<String> general = new ArrayList<>();
		List<String> other = new ArrayList<>();
		for (String section : sections) {
			switch (Character.toUpperCase(section.charAt(0))) {
			case 'C' -> classic.add(section);
			case 'G' -> general.add(section);
			default -> other.add(section);
			}
		}

		String columns = """
				<div class="flex items-start gap-3">
				    <div class="flex-1 min-w-0">%s</div>
				    <div class="flex-1 min-w-0">%s</div>
				</div>
				""".formatted(navigation("index.title", "Sections", classic, "C*"), navigation("index.title", "Sections", general, "G*"));
		return CALENDAR_LINK + columns + (other.isEmpty() ? "" : navigation("section.code", "Section", other));
	}

	private static String navigation(String key, String title, Iterable<String> codes) {
		return navigation(key, title, codes, "");
	}

	private static String navigation(String key, String title, Iterable<String> codes, String prefix) {
		String header = """
				<th class="px-4 py-3" scope="col"><span data-i18n="%s">%s</span> %s</th>
				""".formatted(key, title, prefix);
		StringBuilder rows = new StringBuilder();
		for (String code : codes) {
			rows.append("""

					                <tr class="border-b last:border-b-0 hover:bg-gray-50">

					                    <td class="px-4 py-3 font-medium">
					                        <a class="underline" href="%1$s/">%1$s</a>
					                    </td>

					                </tr>
					""".formatted(code)).append(" ".repeat(12));
		}
		return table(header, rows.toString());
	}

	private String listing(Scope level, Iterable<Session> group) {
		String prefix = switch (level) {
		case ALL -> "Section Subject Year ";
		case SUBJECTS -> "Year ";
		default -> "";
		};
		String headers = List.of((prefix + "Date Season Subtype Name Language Attachments").split(" "))
				.stream()
				.map(title -> "                    <th class=\"px-4 py-3\" data-i18n=\"" + title.toLowerCase(Locale.ROOT) + "\">" + title
						+ "</th>")
				.collect(Collectors.joining("\n"));
		StringBuilder rows = new StringBuilder();
		for (Session s : group) {
			String year = s.section() + "/" + s.subject() + "/" + s.year();
			String subtype = s.subtype();
			Path detailFile = detail(root, s);
			if (scope == Scope.FULL ? output.containsKey(detailFile) : Files.isRegularFile(detailFile)) {
				String url = switch (level) {
				case ALL -> "../" + year + "/" + slug(s) + "/";
				case SUBJECTS -> s.year() + "/" + slug(s) + "/";
				default -> slug(s) + "/";
				};
				subtype = "<a class=\"underline\" href=\"" + url + "\">" + subtype + "</a>";
			}
			StringBuilder buttons = new StringBuilder();
			exams.get(s).forEach((type, urls) -> urls.forEach(url -> buttons.append(type.button(url))));
			String dates = calendar.dates(s);
			rows.append("\n                <tr");
			if (level == Scope.YEARS && !dates.isEmpty()) {
				rows.append(" id=\"").append(CalendarPages.anchor(s)).append("\"");
			}
			rows.append(" class=\"border-b hover:bg-gray-50\">\n");
			if (level == Scope.ALL) {
				rows.append(linkCell(s.section(), s.section()))
						.append(linkCell(s.section() + "/" + s.subject(), s.subject()))
						.append(linkCell(year, s.year()));
			} else if (level == Scope.SUBJECTS) {
				rows.append("""

						                    <td class="px-4 py-3">
						                        <a class="underline" href="%1$s/">
						                            %1$s
						                        </a>
						                    </td>
						""".formatted(s.year()));
			}
			rows.append("<td class=\"px-4 py-3 whitespace-nowrap\">").append(dates).append("</td>");
			String name = s.name();
			rows.append("""

					                    <td class="px-4 py-3">
					                        %s
					                    </td>

					                    <td class="px-4 py-3">
					                        %s
					                    </td>

					                    <td class="px-4 py-3 font-medium">
					                        %s
					                    </td>

					                    <td class="px-4 py-3">%s</td>

					                    <td class="px-4 py-3">
					                        <div class="flex flex-wrap gap-2">
					                            %s
					                        </div>
					                    </td>

					                </tr>
					""".formatted(s.season(), subtype, name, languageFlags(s.language()), buttons)).append(" ".repeat(12));
		}
		return table(headers, rows.toString());
	}

	private static String linkCell(String path, String label) {
		return """

				                    <td class="px-4 py-3">
				                        <a
				                            class="underline"
				                            href="../%s/"
				                        >
				                            %s
				                        </a>
				                    </td>
				""".formatted(path, label);
	}
}
