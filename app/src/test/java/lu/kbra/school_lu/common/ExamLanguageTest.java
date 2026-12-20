package lu.kbra.school_lu.common;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import lu.kbra.school_lu.indexexams.IndexExamsMain;
import lu.kbra.school_lu.indexexercises.IndexExercisesMain;

class ExamLanguageTest {
	@Test
	void sortsJanuaryBeforeSummerAndSeptember() {
		var seasons = List.of("SEPTEMBER", "JANUARY", "SUMMER")
				.stream()
				.map(season -> ExamName.exercisePdf(Path.of("GEA_ALLEM_2024_" + season + "_VGERMAN_STATEMENT.pdf")).session())
				.sorted(ExamName.Session.ORDER)
				.map(ExamName.Session::season)
				.toList();
		assertEquals(List.of("JANUARY", "SUMMER", "SEPTEMBER"), seasons);
	}

	@Test
	void mapsLegacySuffixesAndPreservesCanonicalNames() {
		for (String legacy : List.of("", "_NONE", "_VD", "_VF", "_VENGLISH", "_VSPANISH", "_VFRENCH-VGERMAN")) {
			String language = switch (legacy) {
			case "", "_NONE" -> "VNONE";
			case "_VD" -> "VGERMAN";
			case "_VF" -> "VFRENCH";
			default -> legacy.substring(1);
			};
			String filename = "GIN_MATH_2024_SUMMER_REP_PART_A" + legacy + "_DATA.zip";
			String expected = "GIN_MATH_2024_SUMMER_REP_PART-A_" + language + "_DATA.zip";
			assertEquals(expected, ExamName.normalizedFilename(filename));
			assertEquals(expected, ExamName.normalizedFilename(expected));
			var session = ExamName.attachment(Path.of(filename)).session();
			assertEquals("PART-A", session.name());
			assertEquals(language, session.language());
		}
	}

	@Test
	void indexesLanguagesSeparatelyAndPreservesTheOriginalPartOnLinks(@TempDir Path repo) throws IOException {
		Path exams = Files.createDirectory(repo.resolve("exams"));
		for (String language : List.of("VGERMAN", "VFRENCH", "VNONE")) {
			Path pdf = Files.writeString(exams.resolve("GIN_MATH_2024_SUMMER_" + language + "_STATEMENT.pdf"), "sample");
			Files.createDirectory(ExamFiles.output(pdf));
			Files.writeString(ExamFiles.index(pdf), "Index,Name,PosX,PosY,Width,Height,Tags\n1,Question 1,0,1,2,3,test\n");
		}
		Path alias = exams.resolve("GIG_MATH_2024_SUMMER_VFRENCH_STATEMENT.pdf");
		Files.createSymbolicLink(alias, Path.of("GIN_MATH_2024_SUMMER_VFRENCH_STATEMENT.pdf"));
		Files.createSymbolicLink(ExamFiles.output(alias), Path.of("GIN_MATH_2024_SUMMER_VFRENCH_STATEMENT"));
		String[] args = { "--repo-root", repo.toString() };
		IndexExamsMain.main(args);
		IndexExercisesMain.main(args);
		for (String filename : List.of("db.csv", "exercises.csv")) {
			try (var parser = IndexCsv.read(exams.resolve(filename))) {
				var rows = parser.getRecords();
				assertEquals(4, rows.size());
				assertEquals("GIN:MATH:2024:SUMMER:NORMAL:VFRENCH:STATEMENT",
						rows.get(0).get(filename.equals("db.csv") ? "Source" : "SourceExam"));
				if (filename.equals("db.csv")) {
					assertTrue(rows.stream().allMatch(row -> row.get("Name").isEmpty()));
				}
				String column = filename.equals("db.csv") ? "Language" : "Name";
				assertEquals(List.of("VFRENCH", "VGERMAN", "VNONE"), rows.stream().skip(1).map(row -> row.get(column)).toList());
			}
		}
	}

	@Test
	void separatesOptionalPartFromMultipleLanguages(@TempDir Path repo) throws IOException {
		Path exams = Files.createDirectory(repo.resolve("exams"));
		Files.createFile(exams.resolve("CI_AMINF_2024_SUMMER_REP_PART-A_VFRENCH-VGERMAN_DATA.zip"));
		IndexExamsMain.main(new String[] { "--repo-root", repo.toString() });
		try (var parser = IndexCsv.read(exams.resolve("db.csv"))) {
			var row = parser.getRecords().get(0);
			assertEquals("PART-A", row.get("Name"));
			assertEquals("VFRENCH-VGERMAN", row.get("Language"));
			assertEquals("DATA", row.get("Qualifier"));
		}
	}
}
