package lu.kbra.school_lu.generator;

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
import lu.kbra.school_lu.generator.PageHtml.Document;

final class ListingPages {
	private final Path root;
	private final Scope scope;
	private final Map<Path, String> output;
	final Map<Session, Map<Document, List<String>>> exams = new LinkedHashMap<>();

	ListingPages(final Path root, final Scope scope, final Map<Path, String> output) {
		this.root = root;
		this.scope = scope;
		this.output = output;
	}

	private boolean includes(final Scope page) {
		return this.scope == Scope.FULL || this.scope == page;
	}

	final Map<Session, Set<String>> sources = new LinkedHashMap<>();
	final CalendarPages calendar = new CalendarPages();
	private final Map<String, Set<String>> sections = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

	void load(final Path file) throws IOException {
		try (var csv = PageHtml.read(file, "Attachement")) {
			for (final var row : csv) {
				final Session s = PageHtml.session(row);
				if (row.isSet("Date")) {
					this.calendar.add(s, row.get("Date").strip());
				}
				this.sections.computeIfAbsent(s.section(), k -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)).add(s.subject());
				final var attachments = this.exams.computeIfAbsent(s, k -> new EnumMap<>(Document.class));
				final String url = row.get("Attachement").strip();
				if (!url.isEmpty()) {
					final var type = Document.valueOf(row.get("Qualifier").strip().toUpperCase(Locale.ROOT));
					attachments.computeIfAbsent(type, k -> new ArrayList<>()).add(url);
					if (row.isSet("Source") && !row.get("Source").isBlank()) {
						this.sources.computeIfAbsent(s, k -> new TreeSet<>()).add(row.get("Source").strip());
					}
				}
			}
		}

	}

	void render() throws IOException {
		if (this.includes(Scope.CALENDAR)) {
			this.calendar.render(this.root, this.sections.keySet(), this.output);
		}
		if (this.includes(Scope.COVERAGE)) {
			new CoveragePages(this.root).render(this.exams, this.output);
		}
		if (this.includes(Scope.INDEX)) {
			this.output.put(this.root.resolve("index.html"),
					PageHtml.template(this.root, "index", "TABLE").replace("{{TABLE}}", ListingPages.sectionIndex(this.sections.keySet())));
		}
		if (this.includes(Scope.SECTIONS)) {
			final String page = PageHtml.template(this.root, "section", "TABLE");
			this.sections.forEach((section, subjects) -> this.output.put(this.root.resolve(section).resolve("index.html"),
					page.replace("{{SECTION}}", section)
							.replace("{{TABLE}}",
									ListingPages.CALENDAR_LINK + ListingPages.navigation("subject.code", "Subject", subjects))));
		}
		if (this.includes(Scope.ALL)) {
			this.output.put(this.root.resolve("all/index.html"),
					PageHtml.template(this.root, "all/index", "TABLE").replace("{{TABLE}}", this.listing(Scope.ALL, this.exams.keySet())));
		}
		if (this.includes(Scope.SUBJECTS)) {
			this.grouped(Scope.SUBJECTS, PageHtml.template(this.root, "subject", "TABLE"));
		}
		if (this.includes(Scope.YEARS)) {
			this.grouped(Scope.YEARS, PageHtml.template(this.root, "year", "TABLE"));
		}
	}

	private void grouped(final Scope level, final String page) {
		final Map<Path, List<Session>> groups = new LinkedHashMap<>();
		for (final Session s : this.exams.keySet()) {
			Path dir = this.root.resolve(s.section()).resolve(s.subject());
			if (level == Scope.YEARS) {
				dir = dir.resolve(s.year());
			}
			groups.computeIfAbsent(dir, k -> new ArrayList<>()).add(s);
		}
		groups.forEach((dir, group) -> {
			final Session s = group.get(0);
			this.output.put(dir.resolve("index.html"),
					page.replace("{{SECTION}}", s.section())
							.replace("{{SUBJECT}}", s.subject())
							.replace("{{YEAR}}", s.year())
							.replace("{{TABLE}}", this.listing(level, group)));
		});
	}

	private static String table(final String headers, final String rows) {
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

	private static String sectionIndex(final Set<String> sections) {
		final List<String> classic = new ArrayList<>();
		final List<String> general = new ArrayList<>();
		final List<String> other = new ArrayList<>();
		for (final String section : sections) {
			switch (Character.toUpperCase(section.charAt(0))) {
			case 'C' -> classic.add(section);
			case 'G' -> general.add(section);
			default -> other.add(section);
			}
		}

		final String columns = """
				<div class="flex items-start gap-3">
				    <div class="flex-1 min-w-0">%s</div>
				    <div class="flex-1 min-w-0">%s</div>
				</div>
				""".formatted(ListingPages.navigation("index.title", "Sections", classic, "C*"),
				ListingPages.navigation("index.title", "Sections", general, "G*"));
		return ListingPages.CALENDAR_LINK + columns + (other.isEmpty() ? "" : ListingPages.navigation("section.code", "Section", other));
	}

	private static String navigation(final String key, final String title, final Iterable<String> codes) {
		return ListingPages.navigation(key, title, codes, "");
	}

	private static String navigation(final String key, final String title, final Iterable<String> codes, final String prefix) {
		final String header = """
				<th class="px-4 py-3" scope="col"><span data-i18n="%s">%s</span> %s</th>
				""".formatted(key, title, prefix);
		final StringBuilder rows = new StringBuilder();
		for (final String code : codes) {
			rows.append("""

					                <tr class="border-b last:border-b-0 hover:bg-gray-50">

					                    <td class="px-4 py-3 font-medium">
					                        <a class="underline" href="%1$s/">%1$s</a>
					                    </td>

					                </tr>
					""".formatted(code)).append(" ".repeat(12));
		}
		return ListingPages.table(header, rows.toString());
	}

	private String listing(final Scope level, final Iterable<Session> group) {
		final String prefix = switch (level) {
		case ALL -> "Section Subject Year ";
		case SUBJECTS -> "Year ";
		default -> "";
		};
		final String headers = List.of((prefix + "Date Season Subtype Name Language Attachments").split(" "))
				.stream()
				.map(title -> "                    <th class=\"px-4 py-3\" data-i18n=\"" + title.toLowerCase(Locale.ROOT) + "\">" + title
						+ "</th>")
				.collect(Collectors.joining("\n"));
		final StringBuilder rows = new StringBuilder();
		for (final Session s : group) {
			final String year = s.section() + "/" + s.subject() + "/" + s.year();
			String subtype = s.subtype();
			final Path detailFile = PageHtml.detail(this.root, s);
			if (this.scope == Scope.FULL ? this.output.containsKey(detailFile) : Files.isRegularFile(detailFile)) {
				final String url = switch (level) {
				case ALL -> "../" + year + "/" + PageHtml.slug(s) + "/";
				case SUBJECTS -> s.year() + "/" + PageHtml.slug(s) + "/";
				default -> PageHtml.slug(s) + "/";
				};
				subtype = "<a class=\"underline\" href=\"" + url + "\">" + subtype + "</a>";
			}
			final StringBuilder buttons = new StringBuilder();
			this.exams.get(s).forEach((type, urls) -> urls.forEach(url -> buttons.append(type.button(url))));
			final String dates = this.calendar.dates(s);
			rows.append("\n                <tr");
			if (level == Scope.YEARS && !dates.isEmpty()) {
				rows.append(" id=\"").append(CalendarPages.anchor(s)).append("\"");
			}
			rows.append(" class=\"border-b hover:bg-gray-50\">\n");
			if (level == Scope.ALL) {
				rows.append(ListingPages.linkCell(s.section(), s.section()))
						.append(ListingPages.linkCell(s.section() + "/" + s.subject(), s.subject()))
						.append(ListingPages.linkCell(year, s.year()));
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
			final String name = s.name();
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
					""".formatted(s.season(), subtype, name, PageHtml.languageFlags(s.language()), buttons)).append(" ".repeat(12));
		}
		return ListingPages.table(headers, rows.toString());
	}

	private static String linkCell(final String path, final String label) {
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
