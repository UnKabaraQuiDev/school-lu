package lu.kbra.school_lu.generator;

import static lu.kbra.school_lu.generator.PageHtml.escape;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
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
		SUMMER,
		SEPTEMBER
	}

	private record Slot(String year, Season season, String subtype) {
		static Slot of(Session s) {
			Season season = switch (s.season()) {
			case "SUMMER", "ETE", "JANUARY" -> Season.SUMMER;
			case "SEPTEMBER", "SEPT" -> Season.SEPTEMBER;
			default -> null;
			};
			return switch (s.subtype()) {
			case "NORMAL", "REP", "AJOU" -> season == null ? null : new Slot(s.year(), season, s.subtype());
			default -> null;
			};
		}
	}

	private record Row(String name, Document type, boolean ajou) {
		Row {
			if (name.equals("AJOU")) {
				name = "";
				ajou = true;
			}
		}

		Row(String name, Document type) {
			this(name, type, false);
		}

		String label() {
			return ajou ? (name.isEmpty() ? "AJOU" : "AJOU " + name) : name;
		}
	}

	private record Attachment(Session session, String path) {
	}

	private final class Subject {
		final Map<Slot, Map<Row, List<Attachment>>> files = new HashMap<>();
		final Map<String, List<Row>> required = new HashMap<>();
		final List<Row> rows = new ArrayList<>();
		final Set<Season> requiredSeasons;

		Subject(String key) {
			requiredSeasons = seasons.getOrDefault(key, Set.of(Season.values()));
			var configuredDocuments = documents.getOrDefault(key, documents.get("DEFAULT"));
			var base = rules.getOrDefault(key, rules.get("DEFAULT"));
			for (String subtype : List.of("NORMAL", "REP", "AJOU")) {
				var defaults = rules.getOrDefault("DEFAULT." + subtype, base);
				var types = rules.getOrDefault(key + "." + subtype, defaults);
				List<Row> requiredRows = configuredDocuments == null
						? types.stream().map(type -> new Row("", type, subtype.equals("AJOU"))).toList()
						: subtype.equals("AJOU") && types.isEmpty() ? List.of()
						: configuredDocuments.stream().map(row -> new Row(row.name, row.type, subtype.equals("AJOU"))).toList();
				required.put(subtype, requiredRows);
				addRows(requiredRows);
			}
		}

		private void addRows(Iterable<Row> types) {
			for (Row row : types) {
				if (!rows.contains(row))
					rows.add(row);
			}
		}

		void add(Slot slot, Session session, Map<Document, List<String>> attachments) {
			// Optional attachments still get a row when at least one exists.
			var byType = files.computeIfAbsent(slot, k -> new HashMap<>());
			attachments.forEach((type, paths) -> {
				Row row = new Row(session.name(), type, session.subtype().equals("AJOU"));
				addRows(List.of(row));
				paths.forEach(path -> byType.computeIfAbsent(row, k -> new ArrayList<>()).add(new Attachment(session, path)));
			});
		}
	}

	private final Path root;
	private final String template;
	private final Map<String, Map<String, Subject>> sections = new TreeMap<>();
	private final Map<String, List<Document>> rules = new HashMap<>();
	private final Map<String, List<Row>> documents = new HashMap<>();
	private final Map<String, Set<Season>> seasons = new HashMap<>();

	CoveragePages(Path root) throws IOException {
		this.root = root;
		template = PageHtml.template(root, "coverage", "TABLE", "TITLE", "SECTIONS", "YEARS");
		Path config = root.resolve("requirements.properties");
		if (Files.exists(config)) {
			String section = "LEGACY";
			for (String line : Files.readAllLines(config)) {
				String rule = line.strip();
				if (rule.isEmpty() || rule.startsWith("#")) {
					continue;
				}
				if (rule.startsWith("[") && rule.endsWith("]")) {
					section = rule.substring(1, rule.length() - 1).strip().toUpperCase(Locale.ROOT);
					if (!Set.of("SEASON", "DOCUMENT").contains(section)) {
						throw new IllegalArgumentException("Invalid requirements section: " + rule);
					}
				} else {
					parseRule(rule.toUpperCase(Locale.ROOT), section);
				}
			}
		}
		rules.putIfAbsent("DEFAULT", List.of(Document.STATEMENT, Document.SOLUTION));
		rules.putIfAbsent("DEFAULT.AJOU", List.of());
	}

	private void parseRule(String rule, String section) {
		String[] pair = rule.split("=", 2);
		String key = pair[0].strip();
		if (pair.length != 2) {
			throw new IllegalArgumentException("Invalid exam requirement: " + rule);
		}
		if (section.equals("SEASON")) {
			if (!key.matches("[A-Z0-9]+_[A-Z0-9_-]+")) {
				throw new IllegalArgumentException("Invalid season requirement: " + rule);
			}
			Set<Season> values = new LinkedHashSet<>();
			for (String token : pair[1].isBlank() ? new String[0] : pair[1].split(",", -1)) {
				values.add(switch (token.strip()) {
				case "SUMMER", "ETE", "JANUARY" -> Season.SUMMER;
				case "SEPTEMBER", "SEPT" -> Season.SEPTEMBER;
				default -> throw new IllegalArgumentException("Invalid season in requirement: " + rule);
				});
			}
			if (seasons.putIfAbsent(key, Set.copyOf(values)) != null) {
				throw new IllegalArgumentException("Duplicate season requirement: " + key);
			}
			return;
		}
		if (section.equals("DOCUMENT")) {
			if (!key.matches("(?:DEFAULT|[A-Z0-9]+_[A-Z0-9_-]+)(?:[.][A-Z0-9_-]+)?")) {
				throw new IllegalArgumentException("Invalid document requirement: " + rule);
			}
			int dot = key.indexOf('.');
			String name = dot < 0 ? "" : key.substring(dot + 1);
			String subjectKey = dot < 0 ? key : key.substring(0, dot);
			List<Row> rows = parseDocuments(pair[1], rule, name);
			String identity = subjectKey + (name.isEmpty() ? "" : "." + name);
			if (!documentKeys.add(identity)) {
				throw new IllegalArgumentException("Duplicate document requirement: " + identity);
			}
			documents.put(subjectKey, mergeRows(documents.get(subjectKey), rows));
			return;
		}
		if (!key.matches("(?:DEFAULT|[A-Z0-9]+_[A-Z0-9_-]+)(?:[.](?:NORMAL|REP|AJOU))?")) {
			throw new IllegalArgumentException("Invalid exam requirement: " + rule);
		}
		Set<Document> types = new LinkedHashSet<>();
		for (String token : pair[1].isBlank() ? new String[0] : pair[1].split(",", -1)) {
			types.add(switch (token.strip()) {
			case "STATEMENT" -> Document.STATEMENT;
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

	private final Set<String> documentKeys = new LinkedHashSet<>();

	private static List<Row> parseDocuments(String value, String rule, String name) {
		List<Row> rows = new ArrayList<>();
		for (String token : value.isBlank() ? new String[0] : value.split(",", -1)) {
			rows.add(new Row(name, switch (token.strip()) {
			case "STATEMENT" -> Document.STATEMENT;
			case "CORRECTION", "CORRIGE", "SOLUTION" -> Document.SOLUTION;
			case "ORAL" -> Document.ORAL;
			case "DATA" -> Document.DATA;
			default -> throw new IllegalArgumentException("Invalid file type in requirement: " + rule);
			}));
		}
		return List.copyOf(rows);
	}

	private static List<Row> mergeRows(List<Row> existing, List<Row> added) {
		List<Row> result = new ArrayList<>(existing == null ? List.of() : existing);
		result.addAll(added);
		return List.copyOf(result);
	}

	private Subject subject(String section, String subject) {
		return sections.computeIfAbsent(section, k -> new TreeMap<>()).computeIfAbsent(subject, k -> new Subject(section + "_" + subject));
	}

	void render(Map<Session, Map<Document, List<String>>> exams, Map<Path, String> output) {
		exams.forEach((s, attachments) -> {
			Slot slot = Slot.of(s);
			if (slot != null) {
				if (slot.subtype.equals("AJOU"))
					slot = new Slot(slot.year, slot.season, "NORMAL");
				subject(s.section(), s.subject()).add(slot, s, attachments);
			}
		});
		// Configured subjects with no files should still appear as missing.
		Set<String> configured = new LinkedHashSet<>();
		configured.addAll(rules.keySet());
		configured.addAll(documents.keySet());
		configured.addAll(seasons.keySet());
		for (String rule : configured) {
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
		var calendar = new TreeMap<String, Set<Season>>(Comparator.reverseOrder());
		for (var subjects : rows.values()) {
			for (var subject : subjects.values()) {
				for (Slot slot : subject.files.keySet()) {
					calendar.computeIfAbsent(slot.year, k -> EnumSet.noneOf(Season.class)).add(slot.season);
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
			terms.add(Season.SUMMER);
			terms.add(Season.SEPTEMBER);
			terms.forEach(season -> {
				List<String> types = List.of("NORMAL", "REP");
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
				Row row = subject.rows.get(i);
				if (i > 0) {
					table.append("<tr>");
				}
				table.append("<th class=\"file\" scope=\"row\"><span class=\"file-name\">")
						.append(escape(row.label()))
						.append("</span><span class=\"file-type\">")
						.append(row.type.name())
						.append("</span></th>");
				for (Slot slot : slots) {
					var files = subject.files.getOrDefault(slot, Map.of()).get(row);
					if (files == null || files.isEmpty()) {
						table.append(subject.requiredSeasons.contains(slot.season)
								&& subject.required.get(row.ajou ? "AJOU" : slot.subtype).contains(row)
								&& (!row.ajou || slot.subtype.equals("NORMAL"))
										? "<td data-i18n-aria-label=\"missing\" aria-label=\"Missing\">✗</td>"
										: "<td></td>");
					} else {
						table.append("<td class=\"found\">");
						for (final Attachment attachment : files) {
							final Session exam = attachment.session;
							final String detail = base + exam.year() + "/" + PageHtml.slug(exam) + "/";
							final String label = escape(exam.language() + " " + row.type.name());
							table.append(
									"<span class=\"coverage-actions\"><a class=\"exam-link\" target=\"_blank\" rel=\"noopener\" href=\"")
									.append(detail)
									.append("\" aria-label=\"Exam page ")
									.append(label)
									.append("\" title=\"Exam page ")
									.append(label)
									.append("\">")
									.append(exam.language().equals("VNONE") ? "🌐" : PageHtml.languageFlags(exam.language()))
									.append("</a>")
									.append("<a class=\"file-link\" target=\"_blank\" rel=\"noopener\" href=\"/data/")
									.append(escape(attachment.path))
									.append("\" aria-label=\"View document ")
									.append(label)
									.append("\" title=\"View document ")
									.append(label)
									.append("\">📄</a></span>");
						}
						table.append("</td>");
					}
				}
				table.append("</tr>\n");
			}
		}
		table.append("</tbody>\n");
	}
}
