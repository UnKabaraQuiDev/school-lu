package lu.kbra.school_lu.categorizer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import lu.kbra.school_lu.common.ExamDates;
import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.IndexCsv;
import lu.kbra.school_lu.indexexams.IndexExamsMain;

class ExamDateTest {
	@Test
	void bulkDatesFreezeCompletedScansAndRespectReviewEdits(@TempDir Path root) throws IOException {
		final Path first = Files.createFile(root.resolve("CA_A_2024_SUMMER_VNONE_STATEMENT.pdf"));
		final Path edited = Files.createFile(root.resolve("CA_B_2024_SUMMER_VNONE_STATEMENT.pdf"));
		final Path dated = Files.createFile(root.resolve("CA_C_2024_SUMMER_VNONE_STATEMENT.pdf"));
		final Path pending = Files.createFile(root.resolve("CA_D_2024_SUMMER_VNONE_STATEMENT.pdf"));
		final Path blank = Files.createFile(root.resolve("CA_E_2024_SUMMER_VNONE_STATEMENT.pdf"));
		final Path invalid = Files.createFile(root.resolve("CA_F_2024_SUMMER_VNONE_STATEMENT.pdf"));
		final Path missing = Files.createFile(root.resolve("CA_G_2024_SUMMER_VNONE_STATEMENT.pdf"));
		final var files = List.of(first, edited, dated, pending, blank, invalid, missing);
		final var cache = new SortedList(root, files);
		final var renamer = new LanguageRenamer();
		renamer.scan(root, new ExamImport.Catalog(), true);
		renamer.saveDate(dated, "2024-06-05");
		final var result = new ExamOcr.Result("2024-06-07", null, "CA", null);
		for (final Path file : List.of(first, edited, dated, blank, invalid))
			cache.scanned(file, result);
		cache.scanned(missing, ExamOcr.Result.EMPTY);
		final var ocr = new OcrBatch(cache, update -> fail());
		final var drafts = Map.of(edited, "2024-06-08", blank, "", invalid, "2024-02-31");
		final var changes = renamer.readyDates(ocr.completed(files), cache, drafts);
		cache.scanned(pending, result);
		assertEquals(List.of(new LanguageRenamer.DateChange(first, "2024-06-07"), new LanguageRenamer.DateChange(edited, "2024-06-08")),
				changes);
		assertEquals(3, renamer.readyDates(ocr.completed(files), cache, drafts).size());
		for (final var change : changes)
			renamer.saveDate(change.file(), change.date());
		assertEquals("2024-06-07", ExamDates.read(root).date(first));
		assertEquals("2024-06-08", ExamDates.read(root).date(edited));
		assertEquals(result, new SortedList(root, files).result(first));
		assertTrue(Files.exists(first));
		ocr.stop();
	}

	@Test
	void importsLegacyDatesWithoutPuttingThemInDestinationNames(@TempDir Path root) throws IOException {
		final String legacy = "CA_MATH_2024_SUMMER_REP_PART-A_VNONE_STATEMENT.pdf";
		final String dated = ExamName.withDate(legacy, "2024-06-07");
		final var fields = ExamImport.parse(dated);
		assertEquals("2024-06-07", fields.date());
		assertEquals(legacy, fields.normalized().relativePath().getFileName().toString());
		final Path raw = Files.writeString(root.resolve(dated), "exam");
		ExamImport.copy(raw, root, fields);
		final Path pdf = root.resolve(fields.relativePath());
		assertEquals("exam", Files.readString(pdf));
		assertEquals("2024-06-07", ExamDates.read(root).explicit(pdf));
		assertEquals(ExamName.attachment(Path.of(legacy)).session(), ExamName.attachment(Path.of(dated)).session());
		assertThrows(IllegalArgumentException.class, () -> ExamDates.validate("2023-02-29"));
	}

	@Test
	void reviewDatesKeepFilesAndLinksAndSurviveLanguageRename(@TempDir Path repo) throws IOException {
		final Path root = Files.createDirectory(repo.resolve("exams"));
		final Path pdf = Files.writeString(root.resolve("CA_MATH_2024_SUMMER_REP_PART-A_VNONE_STATEMENT.pdf"), "exam");
		Files.createDirectory(ExamFiles.output(pdf));
		Files.writeString(ExamFiles.index(pdf), "boxes");
		final Path alias = Files.createSymbolicLink(root.resolve("CB_MATH_2024_SUMMER_REP_PART-A_VNONE_STATEMENT.pdf"), pdf);
		final var renamer = new LanguageRenamer();
		final var catalog = new ExamImport.Catalog();
		renamer.scan(root, catalog, true);
		renamer.saveDate(pdf, "2024-06-07");
		assertTrue(Files.isSameFile(pdf, alias));
		assertEquals("boxes", Files.readString(ExamFiles.index(pdf)));
		assertEquals("2024-06-07", catalog.date(pdf, ""));
		final Path target = LanguageRenamer.target(pdf, "VFRENCH");
		renamer.rename(pdf, "VFRENCH");
		assertTrue(Files.isSameFile(alias, target));
		assertEquals("2024-06-07", ExamDates.read(root).date(target));
		assertEquals("", ExamDates.read(root).explicit(pdf));
		assertEquals("boxes", Files.readString(ExamFiles.index(target)));
	}

	@Test
	void sharesDatesByNamedPartAndSeparatesOralExams(@TempDir Path repo) throws IOException {
		final Path root = Files.createDirectory(repo.resolve("exams"));
		final Path statement = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_PART-A_VFRENCH_STATEMENT.pdf"));
		final Path correction = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_PART-A_VFRENCH_CORRIGE.pdf"));
		final Path data = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_PART-A_VFRENCH_DATA.zip"));
		final Path oral = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_PART-A_VFRENCH_ORAL.pdf"));
		final Path other = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_PART-B_VFRENCH_STATEMENT.pdf"));
		final Path german = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_PART-A_VGERMAN_STATEMENT.pdf"));
		final var dates = ExamDates.read(root);
		dates.set(correction, "2024-06-07");
		assertEquals("", dates.date(german));
		dates.set(german, "2024-09-19");
		assertEquals("", dates.date(oral));
		dates.set(oral, "2024-06-11");
		assertEquals("2024-06-07", dates.date(statement));
		assertEquals("2024-06-07", dates.date(data));
		assertEquals("", dates.date(other));
		assertTrue(dates.conflicts().isEmpty());
		IndexExamsMain.main(new String[] { "--repo-root", repo.toString() });
		try (var csv = IndexCsv.read(root.resolve("db.csv"))) {
			for (final var row : csv) {
				final String expected = row.get("Language").equals("VGERMAN") ? "2024-09-19"
						: row.get("Name").equals("PART-B") ? ""
						: row.get("Qualifier").equals("ORAL") ? "2024-06-11"
						: "2024-06-07";
				assertEquals(expected, row.get("Date"));
			}
		}
		dates.set(statement, "2024-06-08");
		assertEquals("2024-06-08", dates.date(statement));
		assertEquals("2024-06-07", dates.date(correction));
		assertEquals("", dates.date(data));
		assertEquals(1, dates.conflicts().size());
		assertTrue(dates.conflicts().get(0).contains(statement.getFileName().toString()));
		assertTrue(dates.conflicts().get(0).contains(correction.getFileName().toString()));
		dates.set(correction, "");
		assertEquals("2024-06-08", dates.date(correction));
		assertTrue(dates.conflicts().isEmpty());
	}
}
