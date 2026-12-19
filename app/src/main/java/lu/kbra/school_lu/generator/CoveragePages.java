package lu.kbra.school_lu.generator;

import static lu.kbra.school_lu.generator.PageHtml.escape;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import lu.kbra.school_lu.common.ExamName.Session;
import lu.kbra.school_lu.generator.PageHtml.Document;

final class CoveragePages {
	private enum Season {
		JANUARY,
		SUMMER,
		SEPTEMBER
	}

	private record Slot(String year, Season season, String subtype) {
		static Slot of(Session s) {
			Season season = switch (s.season()) {
			case "JANUARY" -> Season.JANUARY;
			case "SUMMER", "ETE" -> Season.SUMMER;
			case "SEPTEMBER", "SEPT" -> Season.SEPTEMBER;
			default -> null;
			};
			return switch (s.subtype()) {
			case "NORMAL", "REP", "AJOU" -> season == null ? null : new Slot(s.year(), season, s.subtype());
			default -> null;
			};
		}
	}

	private final class Subject {
		final Map<Slot, Map<Document, List<String>>> files = new HashMap<>();
		final Map<String, List<Document>> required = new HashMap<>();
		final List<Document> rows = new ArrayList<>();

		Subject(String key) {
			var base = rules.getOrDefault(key, rules.get("DEFAULT"));
			for (String subtype : List.of("NORMAL", "REP", "AJOU")) {
				var defaults = rules.getOrDefault("DEFAULT." + subtype, base);
				var types = rules.getOrDefault(key + "." + subtype, defaults);
				required.put(subtype, types);
				addRows(types);
			}
		}

		private void addRows(Iterable<Document> types) {
			for (Document type : types) {
				if (!rows.contains(type))
					rows.add(type);
			}
		}

		void add(Slot slot, Map<Document, List<String>> attachments) {
			// Optional attachments still get a row when at least one exists.
			addRows(attachments.keySet());
			var byType = files.computeIfAbsent(slot, k -> new EnumMap<>(Document.class));
			attachments.forEach((type, paths) -> byType.computeIfAbsent(type, k -> new ArrayList<>()).addAll(paths));
		}
	}

	private final Path root;
	private final String template;
	private final Map<String, Map<String, Subject>> sections = new TreeMap<>();
	private final Map<String, List<Document>> rules = new HashMap<>();

	CoveragePages(Path root) throws IOException {
		this.root = root;
		template = PageHtml.template(root, "coverage", "TABLE", "TITLE", "SECTIONS", "YEARS");
		Path config = root.resolve("requirements.properties");
		if (Files.exists(config)) {
			for (String line : Files.readAllLines(config)) {
				String rule = line.strip().toUpperCase(Locale.ROOT);
				if (!rule.isEmpty() && !rule.startsWith("#")) {
					parseRule(rule);
				}
			}
		}
		rules.putIfAbsent("DEFAULT", List.of(Document.STATEMENT, Document.SOLUTION));
		rules.putIfAbsent("DEFAULT.AJOU", List.of());
	}

	private void parseRule(String rule) {
		String[] pair = rule.split("=", 2);
		String key = pair[0].strip();
		if (pair.length != 2 || !key.matches("(?:DEFAULT|[A-Z0-9]+_[A-Z0-9_-]+)(?:[.](?:NORMAL|REP|AJOU))?")) {
			throw new IllegalArgumentException("Invalid exam requirement: " + rule);
		}
		Set<Document> types = new LinkedHashSet<>();
		for (String token : pair[1].isBlank() ? new String[0] : pair[1].split(",", -1)) {
			types.add(switch (token.strip()) {
			case "ENONCE", "STATEMENT" -> Document.STATEMENT;
			case "CORRIGE", "SOLUTION" -> Document.SOLUTION;
			case "ORAL" -> Document.ORAL;
			case "DATA" -> Document.DATA;
			default -> throw new IllegalArgumentException("Invalid file type in requirement: " + rule);
			});
		}
		if (rules.putIfAbsent(key, List.copyOf(types)) != null) {
			throw new IllegalArgumentException("Duplicate exam requirement: " + key);
		}
	}

	private Subject subject(String section, String subject) {
		return sections.computeIfAbsent(section, k -> new TreeMap<>()).computeIfAbsent(subject, k -> new Subject(section + "_" + subject));
	}

	void render(Map<Session, Map<Document, List<String>>> exams, Map<Path, String> output) {
		exams.forEach((s, attachments) -> {
			Slot slot = Slot.of(s);
			if (slot != null) {
				subject(s.section(), s.subject()).add(slot, attachments);
			}
		});
		// Configured subjects with no files should still appear as missing.
		for (String rule : rules.keySet()) {
			String key = rule.split("[.]", 2)[0];
			if (!key.equals("DEFAULT")) {
				String[] codes = key.split("_", 2);
				subject(codes[0], codes[1]);
			}
		}
		sections.values().forEach(subjects -> subjects.values().removeIf(subject -> subject.rows.isEmpty()));
		output.put(root.resolve("coverage/index.html"), page("", sections));
		sections.forEach((section, subjects) -> output.put(root.resolve(section).resolve("all/index.html"),
				page(section, Map.of(section, subjects))));
	}

	private String page(String selected, Map<String, Map<String, Subject>> rows) {
		var calendar = new TreeMap<String, EnumMap<Season, Boolean>>(Comparator.reverseOrder());
		for (var subjects : rows.values()) {
			for (var subject : subjects.values()) {
				for (Slot slot : subject.files.keySet()) {
					calendar.computeIfAbsent(slot.year, k -> new EnumMap<>(Season.class))
							.merge(slot.season, slot.subtype.equals("AJOU"), Boolean::logicalOr);
				}
			}
		}
		StringBuilder sectionsMenu = new StringBuilder();
		for (String section : sections.keySet()) {
			sectionsMenu.append("<option value=\"/exam-db/")
					.append(section)
					.append("/all/\"")
					.append(section.equals(selected) ? " selected" : "")
					.append(">")
					.append(section)
					.append("</option>");
		}
		StringBuilder years = new StringBuilder();
		StringBuilder seasons = new StringBuilder();
		StringBuilder subtypes = new StringBuilder();
		StringBuilder yearMenu = new StringBuilder();
		List<Slot> slots = new ArrayList<>();
		calendar.forEach((year, terms) -> {
			int start = slots.size();
			yearMenu.append("<option>").append(year).append("</option>");
			terms.putIfAbsent(Season.SUMMER, false);
			terms.putIfAbsent(Season.SEPTEMBER, false);
			terms.forEach((season, hasAjou) -> {
				List<String> types = hasAjou ? List.of("NORMAL", "REP", "AJOU") : List.of("NORMAL", "REP");
				seasons.append("<th scope=\"colgroup\" colspan=\"").append(types.size()).append("\">").append(season).append("</th>");
				for (String type : types) {
					slots.add(new Slot(year, season, type));
					subtypes.append("<th scope=\"col\">").append(type).append("</th>");
				}
			});
			years.append("<th scope=\"colgroup\" id=\"year-")
					.append(year)
					.append("\" colspan=\"")
					.append(slots.size() - start)
					.append("\"><span>")
					.append(year)
					.append("</span></th>");
		});
		StringBuilder table = new StringBuilder("""
				<thead><tr>
				<th class="section" rowspan="3" scope="col" data-i18n="section">Section</th>
				<th class="subject" rowspan="3" scope="col" data-i18n="subject">Subject</th>
				<th class="file" rowspan="3" scope="col" data-i18n="file">File</th>
				""");
		table.append(years).append("</tr>\n<tr>").append(seasons).append("</tr>\n<tr>").append(subtypes).append("</tr></thead>\n");
		rows.forEach((section, subjects) -> appendSection(table, section, subjects, slots));
		return template.replace("{{TITLE}}", selected.isEmpty() ? "Exam coverage" : "Exam coverage · " + selected)
				.replace("{{REL}}", selected.isEmpty() ? "../" : "../../")
				.replace("{{SUFFIX}}", selected.isEmpty() ? "" : " · " + selected)
				.replace("{{SECTIONS}}", sectionsMenu)
				.replace("{{YEARS}}", yearMenu)
				.replace("{{TABLE}}", table)
				// Include the navigation links supplied by the coverage template.
				.replace("<a href=", "<a target=\"_blank\" rel=\"noopener\" href=");
	}

	private static void appendSection(StringBuilder table, String section, Map<String, Subject> subjects, List<Slot> slots) {
		int height = subjects.values().stream().mapToInt(s -> s.rows.size()).sum();
		if (height == 0)
			return;
		table.append("<tbody>\n<tr><th class=\"section\" scope=\"rowgroup\" rowspan=\"")
				.append(height)
				.append("\"><a href=\"/exam-db/")
				.append(section)
				.append("/all/\">")
				.append(section)
				.append("</a></th>");
		boolean first = true;
		for (var entry : subjects.entrySet()) {
			String code = entry.getKey();
			Subject subject = entry.getValue();
			String base = "/exam-db/" + section + "/" + code + "/";
			if (!first) {
				table.append("<tr>");
			}
			first = false;
			table.append("<th class=\"subject\" rowspan=\"")
					.append(subject.rows.size())
					.append("\">")
					.append(subject.files.isEmpty() ? code : "<a href=\"" + base + "\">" + code + "</a>")
					.append("</th>");
			for (int i = 0; i < subject.rows.size(); i++) {
				Document type = subject.rows.get(i);
				if (i > 0) {
					table.append("<tr>");
				}
				table.append("<th class=\"file\" scope=\"row\">").append(type.name()).append("</th>");
				for (Slot slot : slots) {
					var files = subject.files.getOrDefault(slot, Map.of()).get(type);
					if (files == null || files.isEmpty()) {
						table.append(subject.required.get(slot.subtype).contains(type)
								? "<td data-i18n-aria-label=\"missing\" aria-label=\"Missing\">✗</td>"
								: "<td></td>");
					} else {
						String url = files.size() == 1 ? "/data/" + escape(files.get(0)) : base + slot.year + "/";
						table.append("<td class=\"found\"><a href=\"")
								.append(url)
								.append("\" data-i18n-aria-label=\"available\" aria-label=\"Available\">✓</a></td>");
					}
				}
				table.append("</tr>\n");
			}
		}
		table.append("</tbody>\n");
	}
}
