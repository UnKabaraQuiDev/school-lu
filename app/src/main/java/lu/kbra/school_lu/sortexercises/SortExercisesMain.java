package lu.kbra.school_lu.sortexercises;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.commons.csv.CSVRecord;

import lu.kbra.school_lu.common.IndexCsv;
import lu.kbra.school_lu.common.MaintenanceOptions;
import lu.kbra.school_lu.common.Repository;

public final class SortExercisesMain {
	private static final Pattern EXERCISE = Pattern.compile("\\d+", Pattern.UNICODE_CHARACTER_CLASS);
	private static final Pattern ALTERNATIVE = Pattern.compile("#(\\d+)$", Pattern.UNICODE_CHARACTER_CLASS);

	private record Group(CSVRecord positive, List<CSVRecord> negatives, BigInteger number, BigInteger alternative, double top) {
	}

	private SortExercisesMain() {
	}

	public static void main(String[] args) throws IOException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: SortExercisesMain [--repo-root PATH]");
			return;
		}
		var repo = Repository.fromArgs(args);
		if (!Files.exists(repo.exams())) {
			System.out.println("No exams directory at " + repo.exams());
			return;
		}
		var files = repo.examEntries("index.csv"::equals);
		int edited = 0;
		int errors = 0;
		for (Path file : files) {
			try {
				boolean changed = sort(file);
				System.out.println((changed ? "[INFO] Edited: " : "[INFO] Already correct: ") + file);
				if (changed) {
					edited++;
				}
			} catch (IOException | RuntimeException ex) {
				errors++;
				System.err.println("[WARNING] Skipped " + file + ": " + ex.getMessage());
			}
		}
		System.out.printf("%nStatistics:%n  Files found:   %d%n  Already right: %d%n  Edited:        %d%n  Errors:        %d%n",
				files.size(),
				files.size() - edited - errors,
				edited,
				errors);
	}

	private static boolean sort(Path file) throws IOException {
		List<CSVRecord> rows;
		List<String> headers;
		try (var csv = IndexCsv.read(file)) {
			headers = csv.getHeaderNames();
			rows = csv.getRecords();
		}
		if (headers.isEmpty()) {
			throw new IllegalArgumentException("CSV has no header");
		}
		int indexColumn = headers.lastIndexOf("Index");
		Map<BigInteger, CSVRecord> positives = new LinkedHashMap<>();
		Map<BigInteger, List<CSVRecord>> negatives = new HashMap<>();
		for (var row : rows) {
			if (row.size() > headers.size()) {
				throw new IllegalArgumentException("Unexpected fields on row " + row.getRecordNumber());
			}
			var index = new BigInteger(row.get("Index").strip());
			if (index.signum() > 0 && positives.putIfAbsent(index, row) != null) {
				throw new IllegalArgumentException("Index conflict: " + index + " occurs more than once");
			}
			if (index.signum() < 0) {
				negatives.computeIfAbsent(index.negate(), key -> new ArrayList<>()).add(row);
			}
		}
		for (var index : negatives.keySet()) {
			if (!positives.containsKey(index)) {
				throw new IllegalArgumentException("Index conflict: -" + index + " has no corresponding " + index);
			}
		}

		List<Group> numbered = new ArrayList<>();
		List<Group> unnumbered = new ArrayList<>();
		for (var entry : positives.entrySet()) {
			CSVRecord row = entry.getValue();
			String name = row.get("Name");
			var number = EXERCISE.matcher(name);
			var alternative = ALTERNATIVE.matcher(name);
			var related = negatives.getOrDefault(entry.getKey(), List.of())
					.stream()
					.sorted(Comparator.comparingDouble(SortExercisesMain::top))
					.toList();
			var group = new Group(row,
					related,
					number.find() ? new BigInteger(number.group()) : null,
					alternative.find() ? new BigInteger(alternative.group(1)) : BigInteger.ZERO,
					top(row));
			(group.number() == null ? unnumbered : numbered).add(group);
		}
		numbered.sort(Comparator.comparing(Group::number).thenComparing(Group::alternative).thenComparingDouble(Group::top));
		unnumbered.sort(Comparator.comparingDouble(Group::top));

		// Keep numbered groups in exercise order and insert unnumbered groups by vertical position.
		List<List<String>> sorted = new ArrayList<>();
		int next = 0;
		int index = 1;
		for (var group : numbered) {
			while (next < unnumbered.size() && unnumbered.get(next).top() < group.top()) {
				append(sorted, unnumbered.get(next++), indexColumn, index++, headers.size());
			}
			append(sorted, group, indexColumn, index++, headers.size());
		}
		while (next < unnumbered.size()) {
			append(sorted, unnumbered.get(next++), indexColumn, index++, headers.size());
		}
		if (sorted.equals(rows.stream().map(row -> values(row, headers.size())).toList())) {
			return false;
		}
		IndexCsv.write(file, headers, sorted, "\n", false);
		return true;
	}

	private static double top(CSVRecord row) {
		double y = Double.parseDouble(row.get("PosY"));
		return Math.min(y, y + Double.parseDouble(row.get("Height")));
	}

	private static List<String> values(CSVRecord row, int width) {
		List<String> values = new ArrayList<>(width);
		for (int i = 0; i < width; i++) {
			values.add(row.isSet(i) ? row.get(i) : "");
		}
		return values;
	}

	private static void append(List<List<String>> rows, Group group, int indexColumn, int index, int width) {
		List<String> positive = values(group.positive(), width);
		positive.set(indexColumn, Integer.toString(index));
		rows.add(positive);
		for (var row : group.negatives()) {
			List<String> negative = values(row, width);
			negative.set(indexColumn, Integer.toString(-index));
			rows.add(negative);
		}
	}
}
