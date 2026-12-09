package lu.kbra.school_lu.deduplicate;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import lu.kbra.school_lu.common.ExamFiles;

class RemoveDuplicatedExamsTest {
	@TempDir
	Path temp;

	@Test
	void dryRunDoesNotChangeFilesAndApplyCreatesRelativePdfAndCropLinks() throws IOException {
		Path target = Files.writeString(temp.resolve("B_original.pdf"), "same PDF");
		Path subject = Files.createDirectory(temp.resolve("subject"));
		Path duplicate = Files.writeString(subject.resolve("duplicate.pdf"), "same PDF");
		Path alias = temp.resolve("A_alias.pdf");
		Files.createSymbolicLink(alias, target.getFileName());
		Path duplicateCrop = Files.createDirectory(ExamFiles.output(duplicate));
		Files.writeString(duplicateCrop.resolve("index.csv"), "duplicate index");
		Path unique = Files.writeString(temp.resolve("unique.pdf"), "different PDF");
		Path invalid = Files.writeString(temp.resolve("invalid.pdf"), "another PDF");
		Files.writeString(ExamFiles.output(invalid), "invalid crop entry");
		Path targetCrop = Files.createDirectory(ExamFiles.output(target));
		Files.writeString(targetCrop.resolve("index.csv"), "canonical index");

		RemoveDuplicatedExamsMain.run(temp, false);
		assertFalse(Files.isSymbolicLink(duplicate));
		assertEquals("duplicate index", Files.readString(duplicateCrop.resolve("index.csv")));
		assertFalse(Files.exists(ExamFiles.output(unique)));
		assertFalse(Files.exists(ExamFiles.output(alias)));
		assertTrue(Files.isRegularFile(ExamFiles.output(invalid)));

		RemoveDuplicatedExamsMain.run(temp, true);
		assertEquals(Path.of("../B_original.pdf"), Files.readSymbolicLink(duplicate));
		assertEquals(Path.of("../B_original"), Files.readSymbolicLink(duplicateCrop));
		assertEquals(Path.of("B_original"), Files.readSymbolicLink(ExamFiles.output(alias)));
		assertEquals("canonical index", Files.readString(duplicateCrop.resolve("index.csv")));
		assertTrue(Files.isDirectory(ExamFiles.output(unique)));
		assertTrue(Files.isDirectory(ExamFiles.output(invalid)));
		assertFalse(Files.isSymbolicLink(target));
		RemoveDuplicatedExamsMain.run(temp, true);
		assertEquals(Path.of("../B_original.pdf"), Files.readSymbolicLink(duplicate));
	}

}
