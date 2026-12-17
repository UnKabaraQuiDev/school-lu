package lu.kbra.school_lu.categorizer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.IndexCsv;
import lu.kbra.school_lu.indexexams.IndexExamsMain;

class ExamDateTest {
	@Test
	void datesRoundTripWithoutChangingSessionOrPart() {
		for (String legacy : List.of("CA_MATH_2024_SUMMER_VNONE_ENONCE.pdf",
				"GCC_4LANG-IT_2024_SUMMER_REP_PART-A_VFRENCH-VGERMAN_CORRIGE.pdf",
				"GCF_ALLEM_2024_JANUARY_AJOU_VGERMAN_ORAL.pdf")) {
			var dated = ExamName.withDate(legacy, "2024-06-07");
			var fields = ExamImport.parse(dated);
			assertEquals("2024-06-07", fields.date());
			assertEquals(dated, fields.normalized().relativePath().getFileName().toString());
			assertEquals(legacy, ExamName.withDate(dated, ""));
			assertEquals(ExamName.attachment(Path.of(legacy)).session(), ExamName.attachment(Path.of(dated)).session());
			assertEquals("2024-06-07", ExamName.attachment(Path.of(dated)).date());
			assertThrows(IllegalArgumentException.class, () -> ExamName.withDate(legacy, "2023-02-29"));
			assertThrows(IllegalArgumentException.class, () -> ExamName.withDate(legacy, "07/06/2024"));
		}
	}

	@Test
	void reviewMovesCropsRepairsLinksAndKeepsCachedScans(@TempDir Path repo) throws IOException {
		final Path root = Files.createDirectory(repo.resolve("exams"));
		final Path source = Files.createDirectory(repo.resolve("raw"));
		final Path raw = Files.writeString(source.resolve("raw.pdf"), "exam");
		final var fields = ExamImport.parse("CA_MATH_2024_SUMMER_REP_PART-A_VNONE_ENONCE.pdf");
		final var catalog = new ExamImport.Catalog();
		final var copies = new SortedList(source, root, List.of(raw), catalog);
		ExamImport.copy(raw, root, fields);
		copies.record(raw, fields.relativePaths());
		final Path pdf = root.resolve(fields.relativePath());
		Files.createDirectory(ExamFiles.output(pdf));
		Files.writeString(ExamFiles.index(pdf), "boxes");
		final Path alias = Files.createSymbolicLink(root.resolve("CB_MATH_2024_SUMMER_REP_PART-A_VNONE_ENONCE.pdf"), pdf);
		final Path dated = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_2024-06-05_VGERMAN_DATA.pdf"));
		final var renamer = new LanguageRenamer();
		final var files = renamer.scan(root, catalog, true);
		assertEquals(List.of(pdf, alias, dated), files);
		final var scans = new SortedList(root, files);
		final var result = new ExamOcr.Result("2024-06-07", null, "CA", null);
		scans.scanned(pdf, result);
		final Path target = LanguageRenamer.dateTarget(pdf, result.date());
		assertEquals("CA_MATH_2024_SUMMER_REP_2024-06-07_PART-A_VNONE_ENONCE.pdf", target.getFileName().toString());
		renamer.move(pdf, target);
		scans.renamed(pdf, target);
		assertEquals(result, new SortedList(root, List.of(target)).result(target));
		assertEquals("boxes", Files.readString(ExamFiles.index(target)));
		assertTrue(Files.isSameFile(alias, target));
		assertTrue(new SortedList(source, root, List.of(raw), catalog).contains(raw));
		assertEquals(pdf, LanguageRenamer.dateTarget(target, ""));
		assertThrows(IllegalArgumentException.class, () -> LanguageRenamer.dateTarget(target, result.date()));
		assertEquals("CA_MATH_2024_SUMMER_REP_2024-06-07_PART-A_VFRENCH_ENONCE.pdf",
				LanguageRenamer.target(target, "VFRENCH").getFileName().toString());
		IndexExamsMain.main(new String[] { "--repo-root", repo.toString() });
		try (var csv = IndexCsv.read(root.resolve("db.csv"))) {
			final var rows = csv.getRecords();
			assertEquals(List.of("2024-06-05", "2024-06-07", ""), rows.stream().map(row -> row.get("Date")).toList());
			assertEquals("PART-A", rows.get(1).get("Name"));
			assertEquals("CA:MATH:2024:SUMMER:REP:PART-A_VNONE:STATEMENT", rows.get(2).get("Source"));
		}
	}
}
