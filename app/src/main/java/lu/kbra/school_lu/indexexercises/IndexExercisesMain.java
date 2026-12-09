package lu.kbra.school_lu.indexexercises;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.apache.commons.csv.CSVRecord;

import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.ExamName.Session;
import lu.kbra.school_lu.common.IndexCsv;
import lu.kbra.school_lu.common.MaintenanceOptions;
import lu.kbra.school_lu.common.Repository;

public final class IndexExercisesMain {
	private static final List<String> HEADER = List.of("Section",
			"Subject",
			"Year",
			"Subtype",
			"Season",
			"Name",
			"Source",
			"Exercise Index",
			"Qualifier",
			"Alternative Index",
			"Additive box",
			"Subtractive boxes",
			"Attachment",
			"Tags",
			"SourceExam");
	private static final Pattern EXERCISE = Pattern.compile(" (\\d+)", Pattern.UNICODE_CHARACTER_CLASS);
	private static final Pattern ALTERNATIVE = Pattern.compile("#(\\d+)$", Pattern.UNICODE_CHARACTER_CLASS);
	private static final Comparator<Exercise> ORDER = Comparator.comparing(Exercise::number)
			.thenComparing(Exercise::alternative)
			.thenComparing(Exercise::qualifier);

	private record Exercise(
			String qualifier,
			BigInteger number,
			BigInteger alternative,
			String source,
			String sourceExam,
			String examName,
			String additive,
			String subtractive,
			String image) {
		List<Object> row(Session session, Set<String> tags) {
			String tagList = String.join(" ", tags.stream().sorted(Comparator.comparing(tag -> tag.toLowerCase(Locale.ROOT))).toList());
			return List.of(session.section(),
					session.subject(),
					session.year(),
					session.subtype(),
					session.season(),
					examName,
					source,
					number,
					qualifier,
					alternative,
					additive,
					subtractive,
					image,
					tagList,
					sourceExam);
		}
	}

	private IndexExercisesMain() {
	}

	public static void main(String[] args) throws IOException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: IndexExercisesMain [--repo-root PATH]");
			return;
		}
		var repo = Repository.fromArgs(args);
		var exams = discover(repo);
		List<List<Object>> rows = new ArrayList<>();
		for (var entry : exams.entrySet().stream().sorted(Map.Entry.comparingByKey(Session.ORDER)).toList()) {
			List<Exercise> exercises = new ArrayList<>();
			Map<BigInteger, Set<String>> tags = new HashMap<>();
			for (var document : entry.getValue().entrySet()) {
				collect(repo, document.getValue(), document.getKey(), exercises, tags);
			}
			exercises.sort(ORDER);
			for (Exercise exercise : exercises) {
				rows.add(exercise.row(entry.getKey(), tags.get(exercise.number())));
			}
		}
		Path output = repo.exams().resolve("exercises.csv");
		IndexCsv.write(output, HEADER, rows, "\r\n", false);
		System.out.printf("Wrote %d exercises to %s%n", rows.size(), output);
	}

	private static Map<Session, Map<String, Path>> discover(Repository repo) throws IOException {
		Map<Session, Map<String, Path>> exams = new LinkedHashMap<>();
		// Discover the crop index through its PDF so a linked crop directory can be read directly.
		for (Path pdf : repo.examEntries(name -> name.endsWith(".pdf"))) {
			if (!Files.exists(ExamFiles.index(pdf))) {
				continue;
			}
			ExamName exam = ExamName.exercisePdf(pdf);
			if (exam == null) {
				System.err.println("Skipping unrecognized exercise directory: " + repo.relative(ExamFiles.output(pdf)));
				continue;
			}
			var documents = exams.computeIfAbsent(exam.session(), key -> new TreeMap<>());
			if (documents.putIfAbsent(exam.qualifier(), pdf) != null) {
				System.err.println("Skipping duplicate " + exam.qualifier() + ": " + repo.relative(pdf));
			}
		}
		return exams;
	}

	private static void collect(Repository repo, Path pdf, String qualifier, List<Exercise> exercises, Map<BigInteger, Set<String>> tags)
			throws IOException {
		Path index = ExamFiles.index(pdf);
		Map<BigInteger, List<CSVRecord>> boxes = new TreeMap<>();
		try (var csv = IndexCsv.read(index)) {
			for (var row : csv) {
				if (row.isSet("Index")) {
					try {
						var number = new BigInteger(row.get("Index").strip());
						boxes.computeIfAbsent(number, key -> new ArrayList<>()).add(row);
					} catch (NumberFormatException ex) {
						// Ignore legacy rows with missing or malformed indices.
					}
				}
			}
		}

		ExamName attachment = ExamName.attachment(pdf);
		String sourceExam = ExamName.sourceKey(pdf);
		for (var entry : boxes.entrySet()) {
			BigInteger box = entry.getKey();
			if (box.signum() <= 0) {
				continue;
			}
			String image = repo.relative(ExamFiles.output(pdf).resolve(box + ".webp"));
			for (var row : entry.getValue()) {
				String name = row.isSet("Name") ? row.get("Name") : "";
				var number = EXERCISE.matcher(name);
				if (!number.find()) {
					System.err.printf("No exercise number in box '%s' in %s%n", name, repo.relative(index));
					continue;
				}
				var exercise = new BigInteger(number.group(1));
				var alternative = ALTERNATIVE.matcher(name);
				var alternativeIndex = alternative.find() ? new BigInteger(alternative.group(1)) : BigInteger.ZERO;
				tags.computeIfAbsent(exercise, key -> new LinkedHashSet<>())
						.addAll(ExamFiles.tags(row.isSet("Tags") ? row.get("Tags") : ""));
				String subtractive = String.join(";",
						boxes.getOrDefault(box.negate(), List.of()).stream().map(IndexExercisesMain::formatBox).toList());
				exercises.add(new Exercise(qualifier,
						exercise,
						alternativeIndex,
						repo.relative(pdf),
						sourceExam,
						attachment == null ? "" : attachment.name(),
						formatBox(row),
						subtractive,
						image));
			}
		}
	}

	private static String formatBox(CSVRecord box) {
		double x = Double.parseDouble(box.get("PosX"));
		double y = Double.parseDouble(box.get("PosY"));
		double right = x + Double.parseDouble(box.get("Width"));
		double bottom = y + Double.parseDouble(box.get("Height"));
		return "((" + coordinate(x) + ", " + coordinate(y) + "), (" + coordinate(right) + ", " + coordinate(bottom) + "))";
	}

	// The index uses six significant digits, with scientific notation at the same thresholds as %g.
	private static String coordinate(double value) {
		if (!Double.isFinite(value)) {
			return Double.isNaN(value) ? "nan"
					: value < 0 ? "-inf"
					: "inf";
		}
		if (value == 0) {
			return Double.doubleToRawLongBits(value) < 0 ? "-0" : "0";
		}
		var rounded = new BigDecimal(value, new MathContext(6, RoundingMode.HALF_EVEN)).stripTrailingZeros();
		int exponent = rounded.precision() - rounded.scale() - 1;
		if (exponent >= -4 && exponent < 6) {
			return rounded.toPlainString();
		}
		return rounded.movePointLeft(exponent).toPlainString() + String.format(Locale.ROOT, "e%+03d", exponent);
	}
}
