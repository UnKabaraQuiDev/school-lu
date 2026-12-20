package lu.kbra.school_lu.validate;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ValidateExamsMainTest {
	@TempDir
	Path root;

	@Test
	void collectsAllMismatchesAndBrokenLinksWithoutChangingFiles() throws IOException {
		Path pdf = Files.createFile(root.resolve("CI_SCIPR_2024_SUMMER_VFRENCH_STATEMENT.pdf"));
		Path zip = Files.createFile(root.resolve("CI_SCIPR_2024_SUMMER_VNONE_DATA.zip"));
		Path child = Files.createSymbolicLink(root.resolve("CA_SCIPR_2024_SUMMER_VENGLISH_STATEMENT.pdf"), pdf.getFileName());
		Path missing = Path.of("CA_MATH_2023_SUMMER_VGERMAN_STATEMENT.pdf");
		Files.createSymbolicLink(root.resolve("CC_MATH_2023_SUMMER_VGERMAN_STATEMENT.pdf"), missing);
		var errors = ValidateExamsMain.validate(root);
		assertEquals(3, errors.size());
		for (Path file : new Path[] { zip, child }) {
			assertTrue(
					errors.stream().anyMatch(e -> e.contains(file.getFileName().toString()) && e.contains(pdf.getFileName().toString())));
		}
		assertTrue(errors.stream().anyMatch(e -> e.contains(missing.toString())));
		assertEquals(pdf.getFileName(), Files.readSymbolicLink(child));
		assertTrue(Files.exists(zip));
	}

	@Test
	void separatesSessionsAndPartsAndAcceptsMatchingMultilingualVersions() throws IOException {
		String base = "CI_MATH-1_2024_JANUARY_REP_";
		Path pdf = Files.createFile(root.resolve(base + "PART-A_VFRENCH-VGERMAN_STATEMENT.pdf"));
		Files.createFile(root.resolve(base + "PART-B_VENGLISH_STATEMENT.pdf"));
		Files.createFile(root.resolve(base + "PART-A_VFRENCH-VGERMAN_DATA.zip"));
		Files.createSymbolicLink(root.resolve("CB_MATH_2024_JANUARY_VFRENCH-VGERMAN_STATEMENT.pdf"), pdf);
		assertTrue(ValidateExamsMain.validate(root).isEmpty());
		Files.createFile(root.resolve(base + "PART-A_VENGLISH_CORRIGE.pdf"));
		Files.createFile(root.resolve("CI_MATH-1_2024_JANUARY_PART-A_VFRENCH-VGERMAN_DATA.zip"));
		assertEquals(2, ValidateExamsMain.validate(root).size());
	}

	@Test
	void matchesNamedSupplementsAndExtractedStatements() throws IOException {
		String base = "CI_AMINF_2024_SUMMER_";
		Path folder = Files.createDirectory(root.resolve("extracted"));
		Files.createFile(folder.resolve(base + "VFRENCH_STATEMENT.pdf"));
		Files.createFile(folder.resolve(base + "FUNCTIONS_VFRENCH_DATA.pdf"));
		Files.createFile(root.resolve(base + "VFRENCH_DATA.zip"));
		assertTrue(ValidateExamsMain.validate(root).isEmpty());
		Files.createFile(root.resolve(base + "VENGLISH_STATEMENT.pdf"));
		assertEquals(1, ValidateExamsMain.validate(root).size());
	}

	@Test
	void logsConflictingWrittenDatesButAllowsDifferentLanguagesAndOralDates(@TempDir Path root) throws IOException {
		final Path statement = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_VFRENCH_STATEMENT.pdf"));
		final Path correction = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_VFRENCH_CORRIGE.pdf"));
		final Path oral = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_VFRENCH_ORAL.pdf"));
		final Path german = Files.createFile(root.resolve("CA_MATH_2024_SUMMER_VGERMAN_STATEMENT.pdf"));
		final var dates = lu.kbra.school_lu.common.ExamDates.read(root);
		dates.set(statement, "2024-06-07");
		dates.set(oral, "2024-06-12");
		dates.set(german, "2024-09-19");
		assertTrue(ValidateExamsMain.validate(root).isEmpty());
		dates.set(correction, "2024-06-08");
		final var errors = ValidateExamsMain.validate(root);
		assertEquals(1, errors.size());
		assertTrue(errors.get(0).startsWith("Conflicting exam dates:"));
	}

}
