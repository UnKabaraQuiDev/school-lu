package lu.kbra.school_lu.generator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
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
	private static final DateTimeFormatter WEEKDAY = DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH);
	// The date describes an attachment, but should not change an exam's URL or reuse key.
	private final Map<Session, Set<LocalDate>> dates = new HashMap<>();

	void add(Session session, String value) {
		if (value.isEmpty())
			return;
		try {
			dates.computeIfAbsent(session, ignored -> new TreeSet<>()).add(LocalDate.parse(value));
		} catch (DateTimeParseException ex) {
			throw new IllegalArgumentException("Invalid exam date " + value + " for " + session, ex);
		}
	}

	String dates(Session session) {
		return dates.getOrDefault(session, Set.of())
				.stream()
				.map(date -> "<time datetime=\"" + date + "\">" + date + "</time>")
				.collect(Collectors.joining(", "));
	}

	static String anchor(Session s) {
		return s.section() + "-" + s.subject() + "-" + s.year() + "-" + PageHtml.slug(s);
	}

	void render(Path root, Set<String> sections, Map<Path, String> output) throws IOException {
		String template;
		try (var input = CalendarPages.class.getResourceAsStream("/calendar.template.html")) {
			if (input == null)
				throw new IOException("Missing calendar template");
			template = new String(input.readAllBytes(), StandardCharsets.UTF_8);
		}
		var groups = new TreeMap<String, Map<LocalDate, List<Session>>>();
		groups.put("", new TreeMap<>());
		sections.forEach(section -> groups.put(section, new TreeMap<>()));
		dates.forEach((session, days) -> {
			for (String key : List.of("", session.section())) {
				for (LocalDate day : days)
					groups.get(key).computeIfAbsent(day, ignored -> new ArrayList<>()).add(session);
			}
		});
		groups.forEach((section, days) -> {
			Path path = root.resolve(section).resolve("calendar/index.html");
			output.put(path, page(template, section, groups.keySet(), days));
		});
	}

	private String page(String template, String section, Set<String> sections, Map<LocalDate, List<Session>> days) {
		var menu = new StringBuilder();
		for (String code : sections) {
			menu.append("<a href=\"/exam-db/")
					.append(code.isEmpty() ? "" : code + "/")
					.append("calendar/\"")
					.append(section.equals(code) ? " aria-current=\"page\"" : "")
					.append(">")
					.append(code.isEmpty() ? "All sections" : code)
					.append("</a>");
		}
		var years = new StringBuilder();
		var content = new StringBuilder();
		if (days.isEmpty())
			content.append("<p>No exam dates have been recorded yet.</p>");
		YearMonth previous = null;
		for (var entry : days.entrySet()) {
			LocalDate day = entry.getKey();
			YearMonth month = YearMonth.from(day);
			if (!month.equals(previous)) {
				content.append("<h2");
				if (previous == null || previous.getYear() != day.getYear()) {
					years.append("<a href=\"#year-").append(day.getYear()).append("\">").append(day.getYear()).append("</a>");
					content.append(" id=\"year-").append(day.getYear()).append("\"");
				}
				content.append(">").append(MONTH.format(day)).append("</h2>\n");
				previous = month;
			}
			content.append("<article><h3><time datetime=\"")
					.append(day)
					.append("\">")
					.append(day)
					.append("</time>")
					.append(WEEKDAY.format(day))
					.append("</h3><ul>\n");
			entry.getValue().sort(Session.ORDER.thenComparing(Session::subtype));
			for (Session exam : entry.getValue()) {
				content.append("<li><a href=\"/exam-db/")
						.append(exam.section())
						.append("/")
						.append(exam.subject())
						.append("/")
						.append(exam.year())
						.append("/#")
						.append(anchor(exam))
						.append("\">")
						.append(exam.section())
						.append(" · ")
						.append(exam.subject())
						.append("</a><span>")
						.append(exam.season())
						.append(" · ")
						.append(exam.subtype());
				if (!exam.name().isEmpty())
					content.append(" · ").append(exam.name());
				content.append("</span><span>").append(PageHtml.languageFlags(exam.language())).append("</span></li>\n");
			}
			content.append("</ul></article>\n");
		}
		return template.replace("{{TITLE}}", section.isEmpty() ? "Exam calendar" : "Exam calendar · " + section)
				.replace("{{COVERAGE}}", "/exam-db/" + (section.isEmpty() ? "coverage/" : section + "/all/"))
				.replace("{{SECTIONS}}", menu)
				.replace("{{YEARS}}", years)
				.replace("{{DAYS}}", content);
	}
}
