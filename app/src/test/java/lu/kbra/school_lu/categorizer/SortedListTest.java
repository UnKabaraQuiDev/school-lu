package lu.kbra.school_lu.categorizer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SortedListTest {
	@TempDir
	Path temp;

	@Test
	void checksIdenticalFilesAcrossFoldersAndSkipsDifferentBytesOfTheSameSize() throws IOException {
		final Path source = Files.createDirectory(this.temp.resolve("raw"));
		final Path first = Files.writeString(source.resolve("a.pdf"), "same");
		final Path second = Files.copy(first, Files.createDirectory(source.resolve("folder")).resolve("b.pdf"));
		final Path third = Files.copy(first, source.resolve("c.pdf"));
		final Path other = Files.writeString(source.resolve("d.pdf"), "diff");
		final Path output = this.temp.resolve("exams");
		final var pdfs = List.of(first, second, third, other);
		final var catalog = new ExamImport.Catalog();
		final var fields = new ExamImport.Fields("GIN,GIG", "MATH", "2024", "SUMMER", "", "", "VGERMAN", "STATEMENT");
		final var sorted = new SortedList(source, output, pdfs, catalog);
		assertEquals(0, sorted.size());
		ExamImport.copy(second, output, fields);
		sorted.record(second, fields.relativePaths());
		assertEquals(3, sorted.size());
		assertTrue(sorted.contains(first));
		assertTrue(sorted.contains(second));
		assertTrue(sorted.contains(third));
		assertFalse(sorted.contains(other));

		final var reopened = new SortedList(source, output, pdfs, catalog);
		assertEquals(3, reopened.size());
		reopened.deleted(output.resolve(fields.relativePaths().get(0)));
		assertEquals(0, reopened.size());
		assertEquals(0, new SortedList(source, output, pdfs, catalog).size());
	}

	@Test
	void extendsCachedChecksToNewDuplicatesAndClearsReplacedCopies() throws IOException {
		final Path source = Files.createDirectory(this.temp.resolve("raw"));
		final Path first = Files.writeString(source.resolve("original.pdf"), "same");
		final Path output = this.temp.resolve("exams");
		final var catalog = new ExamImport.Catalog();
		final var fields = ExamImport.parse("GIN_MATH_2024_SUMMER_VGERMAN_STATEMENT.pdf");
		final var sorted = new SortedList(source, output, List.of(first), catalog);
		ExamImport.copy(first, output, fields);
		sorted.record(first, fields.relativePaths());
		final Path duplicate = Files.copy(first, source.resolve("renamed.pdf"));
		final Path other = Files.writeString(source.resolve("other.pdf"), "diff");
		final var pdfs = List.of(first, duplicate, other);
		final var reopened = new SortedList(source, output, pdfs, catalog);
		assertTrue(reopened.contains(duplicate));
		assertFalse(reopened.contains(other));
		ExamImport.copy(other, output, fields, true);
		reopened.record(other, fields.relativePaths());
		assertEquals(1, reopened.size());
		assertTrue(reopened.contains(other));
		Files.writeString(other, "edit");
		assertEquals(0, new SortedList(source, output, pdfs, catalog).size());
	}

	@Test
	void restoresCheckmarksByRelativePathAndDestinationAndClearsDeletedCopies() throws IOException {
		final Path source = Files.createDirectory(this.temp.resolve("raw"));
		final Path first = Files.writeString(Files.createDirectory(source.resolve("a")).resolve("été.pdf"), "a");
		final Path second = Files.writeString(Files.createDirectory(source.resolve("b")).resolve("été.pdf"), "b");
		final Path output = this.temp.resolve("exams");
		final var catalog = new ExamImport.Catalog();
		final var fields = new ExamImport.Fields("GIN,GIG", "MATH", "2024", "SUMMER", "", "", "VGERMAN", "STATEMENT");
		final var pdfs = List.of(first, second);
		final var sorted = new SortedList(source, output, pdfs, catalog);
		ExamImport.copy(first, output, fields);
		sorted.record(first, fields.relativePaths());
		assertTrue(Files.isRegularFile(source.resolve("sorted.list")));
		assertEquals("", sorted.warning());
		assertEquals(0, new SortedList(source, this.temp.resolve("other"), pdfs, catalog).size());
		final var reopened = new SortedList(source, output, pdfs, catalog);
		assertTrue(reopened.contains(first));
		assertFalse(reopened.contains(second));
		assertEquals(pdfs, ExamImport.sources(source, output));
		final Path removed = output.resolve(fields.relativePaths().get(1));
		reopened.deleted(removed);
		assertFalse(new SortedList(source, output, pdfs, catalog).contains(first));
		sorted.record(first, fields.relativePaths());
		Files.delete(removed);
		assertFalse(new SortedList(source, output, pdfs, catalog).contains(first));
	}

	@Test
	void restoresLegacyCompoundSubjectsAndPartNames() throws IOException {
		final Path source = Files.createDirectory(this.temp.resolve("raw"));
		final Path pdf = Files.writeString(source.resolve("raw.pdf"), "same");
		final Path output = this.temp.resolve("exams");
		final var catalog = new ExamImport.Catalog();
		final var sorted = new SortedList(source, output, List.of(pdf), catalog);
		sorted.record(pdf, List.of(Path.of("CB/CB_CHINO_4LANG/CB_4LANG_CHINO_2024_SUMMER_PART_A_VNONE_STATEMENT.pdf")));
		final Path folder = Files.createDirectories(output.resolve("CB/CB_4LANG-CHINO"));
		Files.copy(pdf, folder.resolve("CB_4LANG-CHINO_2024_SUMMER_PART-A_VNONE_STATEMENT.pdf"));
		assertTrue(new SortedList(source, output, List.of(pdf), catalog).contains(pdf));
	}

	@Test
	void recoversIdenticalCopiesOnlyOnFirstLoad() throws IOException {
		final Path source = Files.createDirectory(this.temp.resolve("raw"));
		final Path pdf = Files.writeString(source.resolve("raw.pdf"), "same");
		final Path other = Files.writeString(source.resolve("other.pdf"), "diff");
		final Path output = Files.createDirectory(this.temp.resolve("exams"));
		Files.writeString(output.resolve("GIN_MATH_2024_SUMMER_VGERMAN_STATEMENT.pdf"), "same");
		final var catalog = new ExamImport.Catalog();
		catalog.read(output);
		final var sorted = new SortedList(source, output, List.of(pdf, other), catalog);
		assertTrue(sorted.contains(pdf));
		assertFalse(sorted.contains(other));
		assertTrue(new SortedList(source, output, List.of(pdf, other), new ExamImport.Catalog()).contains(pdf));
	}
}
