package lu.kbra.school_lu.generator;

import static lu.kbra.school_lu.generator.PageHtml.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import lu.kbra.school_lu.common.ExamName.Session;

final class ExercisePages {
	private record ExamKey(String section, String subject, String year, String season, String subtype, String name) {
		ExamKey(Session s) {
			this(s.section(), s.subject(), s.year(), s.season(), s.subtype(), s.name());
		}
	}

	private record Image(int alternative, Document type, String path) {
	}

	private record Link(Document type, String path) {
	}

	private static final class Exam {
		final Set<Link> links = new LinkedHashSet<>();
		final Map<Integer, List<Image>> exercises = new TreeMap<>();
		final Set<Document> documents = EnumSet.noneOf(Document.class);
	}

	private final Path root;
	private final String page;
	private final String exercise;
	private final String image;
	private final Map<Session, Exam> exams = new LinkedHashMap<>();
	private final ReuseTable reuse = new ReuseTable();

	ExercisePages(Path root) throws IOException {
		this.root = root;
		page = template(root, "exam", "EXERCISES", "LINKS", "REUSE");
		exercise = template(root, "exercises", "EXERCISE_TITLE", "CONTENT");
		image = template(root, "exercise-image", "IMG_SRC", "IMG_ALT");
	}

	void render(Path file, Map<Path, String> output, ListingPages listings) throws IOException {
		listings.exams.forEach((session, attachments) -> {
			if (!attachments.isEmpty()) {
				Exam exam = exams.computeIfAbsent(session, k -> new Exam());
				exam.documents.addAll(attachments.keySet());
				attachments.forEach((type, paths) -> paths.forEach(path -> exam.links.add(new Link(type, path))));
			}
		});
		listings.sources.forEach((session, sources) -> sources.forEach(source -> reuse.connect(session, source)));
		try (var csv = read(file, "Source", "Exercise Index", "Alternative Index", "Attachment", "SourceExam")) {
			for (var row : csv) {
				Session session = session(row);
				Exam exam = exams.computeIfAbsent(session, k -> new Exam());
				String qualifier = row.get("Qualifier").strip().toUpperCase(Locale.ROOT);
				Document type = switch (qualifier) {
				case "MISSION", "MISSION STATEMENT", "MISSION_STATEMENT" -> Document.STATEMENT;
				default -> Document.valueOf(qualifier);
				};
				exam.documents.add(type);
				String source = row.get("Source").strip();
				if (!source.isEmpty()) {
					exam.links.add(new Link(type, source));
				}
				int index = Integer.parseInt(row.get("Exercise Index").strip());
				String alt = row.get("Alternative Index").strip();
				exam.exercises.computeIfAbsent(index, k -> new ArrayList<>())
						.add(new Image(alt.isEmpty() ? 0 : Integer.parseInt(alt), type, row.get("Attachment").strip()));
				String parent = row.get("SourceExam").strip();
				if (!parent.isEmpty()) {
					reuse.connect(session, parent);
				}
			}
		}
		Map<ExamKey, List<Session>> languages = new HashMap<>();
		Set<Session> pages = new LinkedHashSet<>();
		exams.forEach((s, exam) -> {
			reuse.markSources(s, exam.documents);
			if (!exam.exercises.isEmpty())
				pages.add(s);
			if (!s.language().equals("VNONE")) {
				languages.computeIfAbsent(new ExamKey(s), k -> new ArrayList<>()).add(s);
			}
		});
		for (var versions : languages.values()) {
			if (versions.size() > 1) {
				versions.sort(Comparator.comparing(Session::language));
				pages.addAll(versions);
			}
		}
		reuse.includeRelated(pages, exams.keySet());
		for (Session s : pages) {
			Exam exam = exams.get(s);
			StringBuilder links = new StringBuilder();
			exam.links.forEach(link -> links.append(link.type.button(link.path)));
			StringBuilder content = new StringBuilder();
			exam.exercises.forEach((index, rows) -> content.append(renderExercise(index, rows)));
			String dates = listings.calendar.dates(s);
			String header = page;
			if (!dates.isEmpty() && !page.contains("{{DATE}}")) {
				// Support the original Pages template until it supplies its own date slot.
				header = page.replace("</h1>", "</h1><p class=\"text-gray-600 mt-1\">{{DATE}}</p>");
			}
			String alternatives = alternatives(s, languages.getOrDefault(new ExamKey(s), List.of()));
			header = optionalSection(header, "REUSE", reuse.render(s));
			header = optionalSection(header, "ALTERNATIVES", alternatives);
			output.put(detail(root, s),
					header.replace("{{TITLE_KEY}}", exam.exercises.isEmpty() ? "exam" : "exercises.title")
							.replace("{{TITLE}}", exam.exercises.isEmpty() ? "Exam" : "Exercises")
							.replace("{{DATE}}", dates)
							.replace("{{SECTION}}", s.section())
							.replace("{{SUBJECT}}", s.subject())
							.replace("{{YEAR}}", s.year())
							.replace("{{SEASON}}", s.season())
							.replace("{{SUBTYPE}}", s.subtype())
							.replace("{{PART}}", s.part())
							.replace("{{LINKS}}", links)
							.replace("{{EXERCISES}}", content));
		}
	}

	private static String alternatives(Session current, List<Session> versions) {
		if (current.language().equals("VNONE"))
			return "";
		StringBuilder links = new StringBuilder();
		for (Session version : versions) {
			if (!version.equals(current)) {
				links.append("""
						<a class="document-link" href="../%s/">%s %s</a>
						""".formatted(slug(version), languageFlags(version.language()), version.language()));
			}
		}
		return links.toString();
	}

	private static String optionalSection(String html, String key, String content) {
		String start = "{{#" + key + "}}";
		String end = "{{/" + key + "}}";
		int from = html.indexOf(start);
		if (from >= 0) {
			int to = html.indexOf(end, from);
			if (to < 0)
				throw new IllegalArgumentException("Missing " + end + " in exam template");
			String section = content.isEmpty() ? "" : html.substring(from + start.length(), to);
			html = html.substring(0, from) + section + html.substring(to + end.length());
		}
		return html.replace("{{" + key + "}}", content);
	}

	private String renderExercise(int index, List<Image> rows) {
		rows.sort(Comparator.comparingInt(Image::alternative).thenComparing(row -> row.type.name()));
		StringBuilder content = new StringBuilder();
		boolean standard = rows.stream().anyMatch(row -> row.type == Document.STATEMENT || row.type == Document.SOLUTION);
		for (boolean mission : List.of(true, false)) {
			for (Image row : rows) {
				if (row.path.isEmpty() || mission != (row.type == Document.STATEMENT)
						|| (!mission && standard && row.type != Document.SOLUTION)) {
					continue;
				}
				String number = index + suffix(row.alternative);
				content.append(image.replace("{{IMG_ALT}}", "Exercise " + number + " " + row.type.key())
						.replace("{{NUMBER}}", number)
						.replace("{{DOCUMENT}}", row.type.key())
						.replace("{{IMG_SRC}}", "/data/" + escape(row.path.replaceFirst("^/+", ""))));
			}
		}
		return exercise.replace("{{EXERCISE_NUMBER}}", Integer.toString(index))
				.replace("{{EXERCISE_TITLE}}", index + suffix(rows.get(0).alternative))
				.replace("{{CONTENT}}", content);
	}

	private static String suffix(int alternative) {
		return alternative == 0 ? "" : " #" + alternative;
	}
}
