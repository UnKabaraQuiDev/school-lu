package lu.kbra.school_lu.generator;

import java.io.IOException;
import java.nio.file.Files;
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
import lu.kbra.school_lu.generator.PageHtml.Document;

final class ExercisePages {
	private record ExamKey(String section, String subject, String year, String season, String subtype, String name) {
		ExamKey(final Session s) {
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

	ExercisePages(final Path root) throws IOException {
		this.root = root;
		this.page = PageHtml.template(root, "exam", "EXERCISES", "LINKS", "REUSE");
		this.exercise = PageHtml.template(root, "exercises", "EXERCISE_TITLE", "CONTENT");
		this.image = PageHtml.template(root, "exercise-image", "IMG_SRC", "IMG_ALT");
	}

	void render(final Path file, final Map<Path, String> output, final ListingPages listings) throws IOException {
		listings.exams.forEach((session, attachments) -> {
			if (!attachments.isEmpty()) {
				final Exam exam = this.exams.computeIfAbsent(session, k -> new Exam());
				exam.documents.addAll(attachments.keySet());
				attachments.forEach((type, paths) -> paths.forEach(path -> exam.links.add(new Link(type, path))));
			}
		});
		listings.sources.forEach((session, sources) -> sources.forEach(source -> this.reuse.connect(session, source)));
		if (Files.isRegularFile(file)) {
			try (var csv = PageHtml.read(file, "Source", "Exercise Index", "Alternative Index", "Attachment", "SourceExam")) {
				for (final var row : csv) {
					final Session session = PageHtml.session(row);
					final Exam exam = this.exams.computeIfAbsent(session, k -> new Exam());
					final String qualifier = row.get("Qualifier").strip().toUpperCase(Locale.ROOT);
					final Document type = switch (qualifier) {
					case "MISSION", "MISSION STATEMENT", "MISSION_STATEMENT" -> Document.STATEMENT;
					default -> Document.valueOf(qualifier);
					};
					exam.documents.add(type);
					final String source = row.get("Source").strip();
					if (!source.isEmpty()) {
						exam.links.add(new Link(type, source));
					}
					final int index = Integer.parseInt(row.get("Exercise Index").strip());
					final String alt = row.get("Alternative Index").strip();
					exam.exercises.computeIfAbsent(index, k -> new ArrayList<>())
							.add(new Image(alt.isEmpty() ? 0 : Integer.parseInt(alt), type, row.get("Attachment").strip()));
					final String parent = row.get("SourceExam").strip();
					if (!parent.isEmpty()) {
						this.reuse.connect(session, parent);
					}
				}
			}
		}
		final Map<ExamKey, List<Session>> languages = new HashMap<>();
		this.exams.forEach((s, exam) -> {
			this.reuse.markSources(s, exam.documents);
			if (!"VNONE".equals(s.language())) {
				languages.computeIfAbsent(new ExamKey(s), k -> new ArrayList<>()).add(s);
			}
		});
		languages.values().forEach(versions -> versions.sort(Comparator.comparing(Session::language)));
		for (final var entry : this.exams.entrySet()) {
			final Session s = entry.getKey();
			final Exam exam = entry.getValue();
			final StringBuilder links = new StringBuilder();
			exam.links.forEach(link -> links.append(link.type.button(link.path)));
			final StringBuilder content = new StringBuilder();
			exam.exercises.forEach((index, rows) -> content.append(this.renderExercise(index, rows)));
			final String dates = listings.calendar.dates(s);
			String header = this.page;
			if (!dates.isEmpty() && !this.page.contains("{{DATE}}")) {
				// Support the original Pages template until it supplies its own date slot.
				header = this.page.replace("</h1>", "</h1><p class=\"text-gray-600 mt-1\">{{DATE}}</p>");
			}
			final String alternatives = ExercisePages.alternatives(s, languages.getOrDefault(new ExamKey(s), List.of()));
			header = ExercisePages.optionalSection(header, "REUSE", this.reuse.render(s));
			header = ExercisePages.optionalSection(header, "ALTERNATIVES", alternatives);
			output.put(PageHtml.detail(this.root, s),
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

	private static String alternatives(final Session current, final List<Session> versions) {
		if ("VNONE".equals(current.language())) {
			return "";
		}
		final StringBuilder links = new StringBuilder();
		for (final Session version : versions) {
			if (!version.equals(current)) {
				links.append("""
						<a class="document-link" href="../%s/">%s %s</a>
						""".formatted(PageHtml.slug(version), PageHtml.languageFlags(version.language()), version.language()));
			}
		}
		return links.toString();
	}

	private static String optionalSection(String html, final String key, final String content) {
		final String start = "{{#" + key + "}}";
		final String end = "{{/" + key + "}}";
		final int from = html.indexOf(start);
		if (from >= 0) {
			final int to = html.indexOf(end, from);
			if (to < 0) {
				throw new IllegalArgumentException("Missing " + end + " in exam template");
			}
			final String section = content.isEmpty() ? "" : html.substring(from + start.length(), to);
			html = html.substring(0, from) + section + html.substring(to + end.length());
		}
		return html.replace("{{" + key + "}}", content);
	}

	private String renderExercise(final int index, final List<Image> rows) {
		rows.sort(Comparator.comparingInt(Image::alternative).thenComparing(row -> row.type.name()));
		final StringBuilder content = new StringBuilder();
		final boolean standard = rows.stream().anyMatch(row -> row.type == Document.STATEMENT || row.type == Document.SOLUTION);
		for (final boolean mission : List.of(true, false)) {
			for (final Image row : rows) {
				if (row.path.isEmpty() || mission != (row.type == Document.STATEMENT)
						|| !mission && standard && row.type != Document.SOLUTION) {
					continue;
				}
				final String number = index + ExercisePages.suffix(row.alternative);
				content.append(this.image.replace("{{IMG_ALT}}", "Exercise " + number + " " + row.type.key())
						.replace("{{NUMBER}}", number)
						.replace("{{DOCUMENT}}", row.type.key())
						.replace("{{IMG_SRC}}", "/data/" + PageHtml.escape(row.path.replaceFirst("^/+", ""))));
			}
		}
		return this.exercise.replace("{{EXERCISE_NUMBER}}", Integer.toString(index))
				.replace("{{EXERCISE_TITLE}}", index + ExercisePages.suffix(rows.get(0).alternative))
				.replace("{{CONTENT}}", content);
	}

	private static String suffix(final int alternative) {
		return alternative == 0 ? "" : " #" + alternative;
	}
}
