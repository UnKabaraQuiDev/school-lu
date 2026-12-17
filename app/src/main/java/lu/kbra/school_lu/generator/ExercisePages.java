package lu.kbra.school_lu.generator;

import static lu.kbra.school_lu.generator.PageHtml.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import lu.kbra.school_lu.common.ExamName.Session;

final class ExercisePages {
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

	void render(Path file, Map<Path, String> output, CalendarPages calendar) throws IOException {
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
		exams.forEach((s, exam) -> reuse.markSources(s, exam.documents));
		exams.forEach((s, exam) -> {
			StringBuilder links = new StringBuilder();
			exam.links.forEach(link -> links.append(link.type.button(link.path, false, true)));
			StringBuilder content = new StringBuilder();
			exam.exercises.forEach((index, rows) -> content.append(renderExercise(index, rows)));
			String dates = calendar.dates(s);
			String header = page;
			if (!dates.isEmpty() && !page.contains("{{DATE}}")) {
				// Support the original Pages template until it supplies its own date slot.
				header = page.replace("</h1>", "</h1><p class=\"text-gray-600 mt-1\">{{DATE}}</p>");
			}
			output.put(detail(root, s),
					header.replace("{{DATE}}", dates)
							.replace("{{SECTION}}", s.section())
							.replace("{{SUBJECT}}", s.subject())
							.replace("{{YEAR}}", s.year())
							.replace("{{SEASON}}", s.season())
							.replace("{{SUBTYPE}}", s.subtype())
							.replace("{{PART}}", s.part())
							.replace("{{REUSE}}", reuse.render(s))
							.replace("{{LINKS}}", links)
							.replace("{{EXERCISES}}", content));
		});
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
				String label = mission ? "mission statement" : "solution" + suffix(row.alternative);
				String color = mission ? "blue" : "green";
				content.append(image.replace("{{IMG_ALT}}", "Exercise " + index + " " + label)
						.replace("{{BORDER_COLOR}}", color + "-200")
						.replace("{{BG_COLOR}}", color + "-100")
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
