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
			String additive,
			String subtractive,
			String image) {
		List<Object> row(final Session session, final Set<String> tags) {
			final String tagList = String.join(" ",
					tags.stream().sorted(Comparator.comparing(tag -> tag.toLowerCase(Locale.ROOT))).toList());
			return List.of(session.section(),
					session.subject(),
					session.year(),
					session.subtype(),
					session.season(),
					session.part(),
					this.source,
					this.number,
					this.qualifier,
					this.alternative,
					this.additive,
					this.subtractive,
					this.image,
					tagList,
					this.sourceExam);
		}
	}

	private IndexExercisesMain() {
	}

	public static void main(final String[] args) throws IOException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: IndexExercisesMain [--repo-root PATH]");
			return;
		}
		final var repo = Repository.fromArgs(args);
		final var exams = IndexExercisesMain.discover(repo);
		final List<List<Object>> rows = new ArrayList<>();
		for (final var entry : exams.entrySet().stream().sorted(Map.Entry.comparingByKey(Session.ORDER)).toList()) {
			final List<Exercise> exercises = new ArrayList<>();
			final Map<BigInteger, Set<String>> tags = new HashMap<>();
			for (final var document : entry.getValue().entrySet()) {
				IndexExercisesMain.collect(repo, document.getValue(), document.getKey(), exercises, tags);
			}
			exercises.sort(IndexExercisesMain.ORDER);
			for (final Exercise exercise : exercises) {
				rows.add(exercise.row(entry.getKey(), tags.get(exercise.number())));
			}
		}
		final Path output = repo.exams().resolve("exercises.csv");
		IndexCsv.write(output, IndexExercisesMain.HEADER, rows, "\r\n", false);
		System.out.printf("Wrote %d exercises to %s%n", rows.size(), output);
	}

	private static Map<Session, Map<String, Path>> discover(final Repository repo) throws IOException {
		final Map<Session, Map<String, Path>> exams = new LinkedHashMap<>();
		// Discover the crop index through its PDF so a linked crop directory can be read directly.
		for (final Path pdf : repo.examEntries(name -> name.endsWith(".pdf"))) {
			if (!Files.exists(ExamFiles.index(pdf))) {
				continue;
			}
			final ExamName exam = ExamName.exercisePdf(pdf);
			if (exam == null) {
				System.err.println("Skipping unrecognized exercise directory: " + repo.relative(ExamFiles.output(pdf)));
				continue;
			}
			final var documents = exams.computeIfAbsent(exam.session(), key -> new TreeMap<>());
			if (documents.putIfAbsent(exam.qualifier(), pdf) != null) {
				System.err.println("Skipping duplicate " + exam.qualifier() + ": " + repo.relative(pdf));
			}
		}
		return exams;
	}

	private static void collect(
			final Repository repo,
			final Path pdf,
			final String qualifier,
			final List<Exercise> exercises,
			final Map<BigInteger, Set<String>> tags)
			throws IOException {
		final Path index = ExamFiles.index(pdf);
		final Map<BigInteger, List<CSVRecord>> boxes = new TreeMap<>();
		try (var csv = IndexCsv.read(index)) {
			for (final var row : csv) {
				if (row.isSet("Index")) {
					try {
						final var number = new BigInteger(row.get("Index").strip());
						boxes.computeIfAbsent(number, key -> new ArrayList<>()).add(row);
					} catch (final NumberFormatException ex) {
						// Ignore legacy rows with missing or malformed indices.
					}
				}
			}
		}

		final String sourceExam = ExamName.sourceKey(pdf);
		for (final var entry : boxes.entrySet()) {
			final BigInteger box = entry.getKey();
			if (box.signum() <= 0) {
				continue;
			}
			final String image = repo.relative(ExamFiles.output(pdf).resolve(box + ".webp"));
			for (final var row : entry.getValue()) {
				final String name = row.isSet("Name") ? row.get("Name") : "";
				final var number = IndexExercisesMain.EXERCISE.matcher(name);
				if (!number.find()) {
					System.err.printf("No exercise number in box '%s' in %s%n", name, repo.relative(index));
					continue;
				}
				final var exercise = new BigInteger(number.group(1));
				final var alternative = IndexExercisesMain.ALTERNATIVE.matcher(name);
				final var alternativeIndex = alternative.find() ? new BigInteger(alternative.group(1)) : BigInteger.ZERO;
				tags.computeIfAbsent(exercise, key -> new LinkedHashSet<>())
						.addAll(ExamFiles.tags(row.isSet("Tags") ? row.get("Tags") : ""));
				final String subtractive = String.join(";",
						boxes.getOrDefault(box.negate(), List.of()).stream().map(IndexExercisesMain::formatBox).toList());
				exercises.add(new Exercise(qualifier,
						exercise,
						alternativeIndex,
						repo.relative(pdf),
						sourceExam,
						IndexExercisesMain.formatBox(row),
						subtractive,
						image));
			}
		}
	}

	private static String formatBox(final CSVRecord box) {
		final double x = Double.parseDouble(box.get("PosX"));
		final double y = Double.parseDouble(box.get("PosY"));
		final double right = x + Double.parseDouble(box.get("Width"));
		final double bottom = y + Double.parseDouble(box.get("Height"));
		return "((" + IndexExercisesMain.coordinate(x) + ", " + IndexExercisesMain.coordinate(y) + "), ("
				+ IndexExercisesMain.coordinate(right) + ", " + IndexExercisesMain.coordinate(bottom) + "))";
	}

	// The index uses six significant digits, with scientific notation at the same thresholds as %g.
	private static String coordinate(final double value) {
		if (!Double.isFinite(value)) {
			return Double.isNaN(value) ? "nan"
					: value < 0 ? "-inf"
					: "inf";
		}
		if (value == 0) {
			return Double.doubleToRawLongBits(value) < 0 ? "-0" : "0";
		}
		final var rounded = new BigDecimal(value, new MathContext(6, RoundingMode.HALF_EVEN)).stripTrailingZeros();
		final int exponent = rounded.precision() - rounded.scale() - 1;
		if (exponent >= -4 && exponent < 6) {
			return rounded.toPlainString();
		}
		return rounded.movePointLeft(exponent).toPlainString() + String.format(Locale.ROOT, "e%+03d", exponent);
	}
}
