package lu.kbra.school_lu.generator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import lu.kbra.school_lu.common.ExamName.Session;

final class CalendarPages {
	private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH);
	// The date describes an attachment, but should not change an exam's URL or reuse key.
	private final Map<Session, Set<LocalDate>> dates = new HashMap<>();

	void add(final Session session, final String value) {
		if (value.isEmpty()) {
			return;
		}
		try {
			this.dates.computeIfAbsent(session, ignored -> new TreeSet<>()).add(LocalDate.parse(value));
		} catch (final DateTimeParseException ex) {
			throw new IllegalArgumentException("Invalid exam date " + value + " for " + session, ex);
		}
	}

	String dates(final Session session) {
		return this.dates.getOrDefault(session, Set.of())
				.stream()
				.map(date -> "<time datetime=\"" + date + "\">" + date + "</time>")
				.collect(Collectors.joining(", "));
	}

	static String anchor(final Session s) {
		return s.section() + "-" + s.subject() + "-" + s.year() + "-" + PageHtml.slug(s);
	}

	void render(final Path root, final Set<String> sections, final Map<Path, String> output) throws IOException {
		String template;
		try (var input = CalendarPages.class.getResourceAsStream("/calendar.template.html")) {
			if (input == null) {
				throw new IOException("Missing calendar template");
			}
			template = new String(input.readAllBytes(), StandardCharsets.UTF_8);
		}
		final var groups = new TreeMap<String, Map<LocalDate, List<Session>>>();
		groups.put("", new TreeMap<>());
		sections.forEach(section -> groups.put(section, new TreeMap<>()));
		this.dates.forEach((session, days) -> {
			for (final String key : List.of("", session.section())) {
				for (final LocalDate day : days) {
					groups.get(key).computeIfAbsent(day, ignored -> new ArrayList<>()).add(session);
				}
			}
		});
		groups.forEach((section, days) -> {
			final Path path = root.resolve(section).resolve("calendar/index.html");
			output.put(path, this.page(template, section, groups.keySet(), days));
		});
	}

	private String page(final String template, final String section, final Set<String> sections, final Map<LocalDate, List<Session>> days) {
		final var menu = new StringBuilder();
		for (final String code : sections) {
			menu.append("<a href=\"/exam-db/")
					.append(code.isEmpty() ? "" : code + "/")
					.append("calendar/\"")
					.append(section.equals(code) ? " aria-current=\"page\"" : "")
					.append(">")
					.append(code.isEmpty() ? "<span data-i18n=\"allSections\">All sections</span>" : code)
					.append("</a>");
		}
		final var years = new StringBuilder();
		final var content = new StringBuilder();
		if (days.isEmpty()) {
			content.append("<p data-i18n=\"calendar.empty\">No exam dates have been recorded yet.</p>");
		}
		int previousYear = -1;
		for (final YearMonth month : days.keySet().stream().map(YearMonth::from).distinct().sorted().toList()) {
			content.append("<section");
			if (previousYear != month.getYear()) {
				previousYear = month.getYear();
				years.append("<a href=\"#year-").append(previousYear).append("\">").append(previousYear).append("</a>");
				content.append(" id=\"year-").append(previousYear).append("\"");
			}
			content.append(">\n");
			CalendarPages.appendMonth(content, month, days);
			content.append("</section>\n");
		}
		return template.replace("{{TITLE}}", section.isEmpty() ? "Exam calendar" : "Exam calendar · " + section)
				.replace("{{COVERAGE}}", "/exam-db/" + (section.isEmpty() ? "coverage/" : section + "/all/"))
				.replace("{{REL}}", section.isEmpty() ? "../" : "../../")
				.replace("{{SUFFIX}}", section.isEmpty() ? "" : " · " + section)
				.replace("{{SECTIONS}}", menu)
				.replace("{{YEARS}}", years)
				.replace("{{MONTHS}}", content);
	}

	private static void appendMonth(final StringBuilder content, final YearMonth month, final Map<LocalDate, List<Session>> days) {
		final String id = "month-" + month;
		content.append("<h2 id=\"")
				.append(id)
				.append("\">")
				.append(CalendarPages.MONTH.format(month))
				.append("</h2>\n")
				.append("<div class=\"month\" role=\"region\" tabindex=\"0\" aria-labelledby=\"")
				.append(id)
				.append("\"><table aria-labelledby=\"")
				.append(id)
				.append("\"><thead><tr>");
		for (final DayOfWeek weekday : DayOfWeek.values()) {
			content.append("<th scope=\"col\">").append(weekday.getDisplayName(TextStyle.FULL, Locale.ENGLISH)).append("</th>");
		}
		content.append("</tr></thead>\n<tbody>\n");
		final int firstColumn = month.atDay(1).getDayOfWeek().getValue() - 1;
		for (int start = 1 - firstColumn; start <= month.lengthOfMonth(); start += 7) {
			content.append("<tr>");
			for (int day = start; day < start + 7; day++) {
				if (!month.isValidDay(day)) {
					content.append("<td class=\"outside\"></td>");
				} else {
					final LocalDate date = month.atDay(day);
					CalendarPages.appendDay(content, date, days.get(date));
				}
			}
			content.append("</tr>\n");
		}
		content.append("</tbody></table></div>\n");
	}

	private static void appendDay(final StringBuilder content, final LocalDate day, final List<Session> exams) {
		content.append(exams == null ? "<td>" : "<td class=\"scheduled\">")
				.append("<time datetime=\"")
				.append(day)
				.append("\">")
				.append(day.getDayOfMonth())
				.append("</time>");
		if (exams != null) {
			content.append("<ul>\n");
			exams.sort(Session.ORDER.thenComparing(Session::subtype));
			for (final Session exam : exams) {
				content.append("<li><a href=\"/exam-db/")
						.append(exam.section())
						.append("/")
						.append(exam.subject())
						.append("/")
						.append(exam.year())
						.append("/#")
						.append(CalendarPages.anchor(exam))
						.append("\">")
						.append(exam.section())
						.append(" · ")
						.append(exam.subject())
						.append("</a><span class=\"session\">")
						.append(exam.season())
						.append(" · ")
						.append(exam.subtype());
				if (!exam.name().isEmpty()) {
					content.append(" · ").append(exam.name());
				}
				content.append("</span> <span>").append(PageHtml.languageFlags(exam.language())).append("</span></li>\n");
			}
			content.append("</ul>");
		}
		content.append("</td>");
	}
}
