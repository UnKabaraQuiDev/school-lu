package lu.kbra.school_lu.generator;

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
		static Slot of(final Session s) {
			final Season season = switch (s.season()) {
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
			if ("AJOU".equals(name)) {
				name = "";
				ajou = true;
			}
		}

		Row(final String name, final Document type) {
			this(name, type, false);
		}

		String label() {
			return this.ajou ? this.name.isEmpty() ? "AJOU" : "AJOU " + this.name : this.name;
		}
	}

	private record Attachment(Session session, String path) {
	}

	private final class Subject {
		final Map<Slot, Map<Row, List<Attachment>>> files = new HashMap<>();
		final Map<String, List<Row>> required = new HashMap<>();
		final List<Row> rows = new ArrayList<>();
		final Set<Season> requiredSeasons;

		Subject(final String key) {
			this.requiredSeasons = CoveragePages.this.seasons.getOrDefault(key, Set.of(Season.values()));
			final var configuredDocuments = CoveragePages.this.documents.getOrDefault(key, CoveragePages.this.documents.get("DEFAULT"));
			final var base = CoveragePages.this.rules.getOrDefault(key, CoveragePages.this.rules.get("DEFAULT"));
			for (final String subtype : List.of("NORMAL", "REP", "AJOU")) {
				final var defaults = CoveragePages.this.rules.getOrDefault("DEFAULT." + subtype, base);
				final var types = CoveragePages.this.rules.getOrDefault(key + "." + subtype, defaults);
				final List<Row> requiredRows = configuredDocuments == null
						? types.stream().map(type -> new Row("", type, "AJOU".equals(subtype))).toList()
						: "AJOU".equals(subtype) && types.isEmpty() ? List.of()
						: configuredDocuments.stream().map(row -> new Row(row.name, row.type, "AJOU".equals(subtype))).toList();
				this.required.put(subtype, requiredRows);
				this.addRows(requiredRows);
			}
		}

		private void addRows(final Iterable<Row> types) {
			for (final Row row : types) {
				if (!this.rows.contains(row)) {
					this.rows.add(row);
				}
			}
		}

		void add(final Slot slot, final Session session, final Map<Document, List<String>> attachments) {
			// Optional attachments still get a row when at least one exists.
			final var byType = this.files.computeIfAbsent(slot, k -> new HashMap<>());
			attachments.forEach((type, paths) -> {
				final Row row = new Row(session.name(), type, "AJOU".equals(session.subtype()));
				this.addRows(List.of(row));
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

	CoveragePages(final Path root) throws IOException {
		this.root = root;
		this.template = PageHtml.template(root, "coverage", "TABLE", "TITLE", "SECTIONS", "YEARS");
		final Path config = root.resolve("requirements.properties");
		if (Files.exists(config)) {
			String section = "LEGACY";
			for (final String line : Files.readAllLines(config)) {
				final String rule = line.strip();
				if (rule.isEmpty() || rule.startsWith("#")) {
					continue;
				}
				if (rule.startsWith("[") && rule.endsWith("]")) {
					section = rule.substring(1, rule.length() - 1).strip().toUpperCase(Locale.ROOT);
					if (!Set.of("SEASON", "DOCUMENT").contains(section)) {
						throw new IllegalArgumentException("Invalid requirements section: " + rule);
					}
				} else {
					this.parseRule(rule.toUpperCase(Locale.ROOT), section);
				}
			}
		}
		this.rules.putIfAbsent("DEFAULT", List.of(Document.STATEMENT, Document.SOLUTION));
		this.rules.putIfAbsent("DEFAULT.AJOU", List.of());
	}

	private void parseRule(final String rule, final String section) {
		final String[] pair = rule.split("=", 2);
		final String key = pair[0].strip();
		if (pair.length != 2) {
			throw new IllegalArgumentException("Invalid exam requirement: " + rule);
		}
		if ("SEASON".equals(section)) {
			if (!key.matches("[A-Z0-9]+_[A-Z0-9_-]+")) {
				throw new IllegalArgumentException("Invalid season requirement: " + rule);
			}
			final Set<Season> values = new LinkedHashSet<>();
			for (final String token : pair[1].isBlank() ? new String[0] : pair[1].split(",", -1)) {
				values.add(switch (token.strip()) {
				case "SUMMER", "ETE", "JANUARY" -> Season.SUMMER;
				case "SEPTEMBER", "SEPT" -> Season.SEPTEMBER;
				default -> throw new IllegalArgumentException("Invalid season in requirement: " + rule);
				});
			}
			if (this.seasons.putIfAbsent(key, Set.copyOf(values)) != null) {
				throw new IllegalArgumentException("Duplicate season requirement: " + key);
			}
			return;
		}
		if ("DOCUMENT".equals(section)) {
			if (!key.matches("(?:DEFAULT|[A-Z0-9]+_[A-Z0-9_-]+)(?:[.][A-Z0-9_-]+)?")) {
				throw new IllegalArgumentException("Invalid document requirement: " + rule);
			}
			final int dot = key.indexOf('.');
			final String name = dot < 0 ? "" : key.substring(dot + 1);
			final String subjectKey = dot < 0 ? key : key.substring(0, dot);
			final List<Row> rows = CoveragePages.parseDocuments(pair[1], rule, name);
			final String identity = subjectKey + (name.isEmpty() ? "" : "." + name);
			if (!this.documentKeys.add(identity)) {
				throw new IllegalArgumentException("Duplicate document requirement: " + identity);
			}
			this.documents.put(subjectKey, CoveragePages.mergeRows(this.documents.get(subjectKey), rows));
			return;
		}
		if (!key.matches("(?:DEFAULT|[A-Z0-9]+_[A-Z0-9_-]+)(?:[.](?:NORMAL|REP|AJOU))?")) {
			throw new IllegalArgumentException("Invalid exam requirement: " + rule);
		}
		final Set<Document> types = new LinkedHashSet<>();
		for (final String token : pair[1].isBlank() ? new String[0] : pair[1].split(",", -1)) {
			types.add(switch (token.strip()) {
			case "STATEMENT" -> Document.STATEMENT;
			case "CORRIGE", "SOLUTION" -> Document.SOLUTION;
			case "ORAL" -> Document.ORAL;
			case "DATA" -> Document.DATA;
			default -> throw new IllegalArgumentException("Invalid file type in requirement: " + rule);
			});
		}
		if (this.rules.putIfAbsent(key, List.copyOf(types)) != null) {
			throw new IllegalArgumentException("Duplicate exam requirement: " + key);
		}
	}

	private final Set<String> documentKeys = new LinkedHashSet<>();

	private static List<Row> parseDocuments(final String value, final String rule, final String name) {
		final List<Row> rows = new ArrayList<>();
		for (final String token : value.isBlank() ? new String[0] : value.split(",", -1)) {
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

	private static List<Row> mergeRows(final List<Row> existing, final List<Row> added) {
		final List<Row> result = new ArrayList<>(existing == null ? List.of() : existing);
		result.addAll(added);
		return List.copyOf(result);
	}

	private Subject subject(final String section, final String subject) {
		return this.sections.computeIfAbsent(section, k -> new TreeMap<>())
				.computeIfAbsent(subject, k -> new Subject(section + "_" + subject));
	}

	void render(final Map<Session, Map<Document, List<String>>> exams, final Map<Path, String> output) {
		exams.forEach((s, attachments) -> {
			Slot slot = Slot.of(s);
			if (slot != null) {
				if ("AJOU".equals(slot.subtype)) {
					slot = new Slot(slot.year, slot.season, "NORMAL");
				}
				this.subject(s.section(), s.subject()).add(slot, s, attachments);
			}
		});
		// Configured subjects with no files should still appear as missing.
		final Set<String> configured = new LinkedHashSet<>(this.rules.keySet());
		configured.addAll(this.documents.keySet());
		configured.addAll(this.seasons.keySet());
		for (final String rule : configured) {
			final String key = rule.split("[.]", 2)[0];
			if (!"DEFAULT".equals(key)) {
				final String[] codes = key.split("_", 2);
				this.subject(codes[0], codes[1]);
			}
		}
		this.sections.values().forEach(subjects -> subjects.values().removeIf(subject -> subject.rows.isEmpty()));
		output.put(this.root.resolve("coverage/index.html"), this.page("", this.sections));
		this.sections.forEach((section, subjects) -> output.put(this.root.resolve(section).resolve("all/index.html"),
				this.page(section, Map.of(section, subjects))));
	}

	private String page(final String selected, final Map<String, Map<String, Subject>> rows) {
		final var calendar = new TreeMap<String, Set<Season>>(Comparator.reverseOrder());
		for (final var subjects : rows.values()) {
			for (final var subject : subjects.values()) {
				for (final Slot slot : subject.files.keySet()) {
					calendar.computeIfAbsent(slot.year, k -> EnumSet.noneOf(Season.class)).add(slot.season);
				}
			}
		}
		final StringBuilder sectionsMenu = new StringBuilder();
		for (final String section : this.sections.keySet()) {
			sectionsMenu.append("<option value=\"/exam-db/")
					.append(section)
					.append("/all/\"")
					.append(section.equals(selected) ? " selected" : "")
					.append(">")
					.append(section)
					.append("</option>");
		}
		final StringBuilder years = new StringBuilder();
		final StringBuilder seasons = new StringBuilder();
		final StringBuilder subtypes = new StringBuilder();
		final StringBuilder yearMenu = new StringBuilder();
		final List<Slot> slots = new ArrayList<>();
		calendar.forEach((year, terms) -> {
			final int start = slots.size();
			yearMenu.append("<option>").append(year).append("</option>");
			terms.add(Season.SUMMER);
			terms.add(Season.SEPTEMBER);
			terms.forEach(season -> {
				final List<String> types = List.of("NORMAL", "REP");
				seasons.append("<th scope=\"colgroup\" colspan=\"").append(types.size()).append("\">").append(season).append("</th>");
				for (final String type : types) {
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
		final StringBuilder table = new StringBuilder("""
				<thead><tr>
				<th class="section" rowspan="3" scope="col" data-i18n="section">Section</th>
				<th class="subject" rowspan="3" scope="col" data-i18n="subject">Subject</th>
				<th class="file" rowspan="3" scope="col" data-i18n="file">File</th>
				""");
		table.append(years).append("</tr>\n<tr>").append(seasons).append("</tr>\n<tr>").append(subtypes).append("</tr></thead>\n");
		rows.forEach((section, subjects) -> CoveragePages.appendSection(table, section, subjects, slots));
		return this.template.replace("{{TITLE}}", selected.isEmpty() ? "Exam coverage" : "Exam coverage · " + selected)
				.replace("{{REL}}", selected.isEmpty() ? "../" : "../../")
				.replace("{{SUFFIX}}", selected.isEmpty() ? "" : " · " + selected)
				.replace("{{SECTIONS}}", sectionsMenu)
				.replace("{{YEARS}}", yearMenu)
				.replace("{{TABLE}}", table)
				// Include the navigation links supplied by the coverage template.
				.replace("<a href=", "<a target=\"_blank\" rel=\"noopener\" href=");
	}

	private static void
			appendSection(final StringBuilder table, final String section, final Map<String, Subject> subjects, final List<Slot> slots) {
		final int height = subjects.values().stream().mapToInt(s -> s.rows.size()).sum();
		if (height == 0) {
			return;
		}
		table.append("<tbody>\n<tr><th class=\"section\" scope=\"rowgroup\" rowspan=\"")
				.append(height)
				.append("\"><a href=\"/exam-db/")
				.append(section)
				.append("/all/\">")
				.append(section)
				.append("</a></th>");
		boolean first = true;
		for (final var entry : subjects.entrySet()) {
			final String code = entry.getKey();
			final Subject subject = entry.getValue();
			final String base = "/exam-db/" + section + "/" + code + "/";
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
				final Row row = subject.rows.get(i);
				if (i > 0) {
					table.append("<tr>");
				}
				table.append("<th class=\"file\" scope=\"row\"><span class=\"file-name\">")
						.append(PageHtml.escape(row.label()))
						.append("</span><span class=\"file-type\">")
						.append(row.type.name())
						.append("</span></th>");
				for (final Slot slot : slots) {
					final var files = subject.files.getOrDefault(slot, Map.of()).get(row);
					if (files == null || files.isEmpty()) {
						table.append(subject.requiredSeasons.contains(slot.season)
								&& subject.required.get(row.ajou ? "AJOU" : slot.subtype).contains(row)
								&& (!row.ajou || "NORMAL".equals(slot.subtype))
										? "<td data-i18n-aria-label=\"missing\" aria-label=\"Missing\">✗</td>"
										: "<td></td>");
					} else {
						table.append("<td class=\"found\">");
						for (final Attachment attachment : files) {
							final Session exam = attachment.session;
							final String detail = base + exam.year() + "/" + PageHtml.slug(exam) + "/";
							final String label = PageHtml.escape(exam.language() + " " + row.type.name());
							table.append(
									"<span class=\"coverage-actions\"><a class=\"exam-link\" target=\"_blank\" rel=\"noopener\" href=\"")
									.append(detail)
									.append("\" aria-label=\"Exam page ")
									.append(label)
									.append("\" title=\"Exam page ")
									.append(label)
									.append("\">")
									.append("VNONE".equals(exam.language()) ? "🌐" : PageHtml.languageFlags(exam.language()))
									.append("</a>")
									.append("<a class=\"file-link\" target=\"_blank\" rel=\"noopener\" href=\"/data/")
									.append(PageHtml.escape(attachment.path))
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
