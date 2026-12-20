package lu.kbra.school_lu.categorizer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import lu.kbra.school_lu.common.ExamFiles;

class LanguageRenamerTest {
	@TempDir
	Path root;

	@Test
	void filtersByMarkerAndOnlyChangesTheLanguage() throws IOException {
		final Path folder = Files.createDirectories(root.resolve("custom/subfolder"));
		final Path file = Files.writeString(folder.resolve("GEA_MATH_2024_JANUARY_REP_PART_A_VNONE_STATEMENT.PDF"), "exam");
		Files.writeString(folder.resolve("GEA_MATH_2024_JANUARY_VNONE_DATA.zip"), "zip");
		Files.writeString(folder.resolve("GEA_MATH_2024_JANUARY_VNONE_VFRENCH_STATEMENT.pdf"), "other");
		Files.writeString(folder.resolve("GEA_MATH_2024_JANUARY_STATEMENT.pdf"), "legacy");
		final var renamer = new LanguageRenamer();
		assertEquals(List.of(file), renamer.scan(root, new ExamImport.Catalog()));
		for (String invalid : List.of("", "VNONE", "vnone", "None", "V../BAD")) {
			assertThrows(IllegalArgumentException.class, () -> renamer.rename(file, invalid));
		}
		final Path hardLink = Files.createLink(root.resolve("original"), file);
		renamer.rename(file, " venglish ");
		assertTrue(Files.isSameFile(hardLink, folder.resolve("GEA_MATH_2024_JANUARY_REP_PART-A_VENGLISH_STATEMENT.PDF")));
		assertFalse(Files.exists(file));
		assertTrue(renamer.scan(root, new ExamImport.Catalog()).isEmpty());
		assertFalse(Files.exists(root.resolve("sorted.list")));
	}

	@Test
	void keepsPdfAndCropLinksWorkingWhicheverIsRenamedFirst() throws IOException {
		final Path pdf = Files.writeString(root.resolve("GIN_MATH_2024_SUMMER_VNONE_STATEMENT.pdf"), "exam");
		final Path crop = Files.createDirectory(ExamFiles.output(pdf));
		Files.writeString(crop.resolve("index.csv"), "boxes");
		final Path alias = Files.createDirectory(root.resolve("other")).resolve("GIG_MATH_2024_SUMMER_VNONE_STATEMENT.pdf");
		Files.createSymbolicLink(alias, alias.getParent().relativize(pdf));
		Files.createSymbolicLink(ExamFiles.output(alias), alias.getParent().relativize(crop));
		final var renamer = new LanguageRenamer();
		final var catalog = new ExamImport.Catalog();
		assertEquals(2, renamer.scan(root, catalog).size());
		final Path renamedAlias = LanguageRenamer.target(alias, "VFRENCH");
		renamer.rename(alias, "VFRENCH");
		assertTrue(Files.isSameFile(pdf, renamedAlias));
		final Path renamed = LanguageRenamer.target(pdf, "VGERMAN");
		renamer.rename(pdf, "VGERMAN");
		assertTrue(Files.isSymbolicLink(renamedAlias));
		assertTrue(Files.isSameFile(renamed, renamedAlias));
		assertEquals("boxes", Files.readString(ExamFiles.index(renamedAlias)));
		assertFalse(Files.exists(crop));
	}

	@Test
	void rejectsConflictsAndRollsBackWhenALinkChanged() throws IOException {
		final Path file = Files.writeString(root.resolve("GIN_MATH_2024_SUMMER_VNONE_STATEMENT.pdf"), "exam");
		final Path alias = Files.createSymbolicLink(root.resolve("alias.pdf"), file);
		final var renamer = new LanguageRenamer();
		renamer.scan(root, new ExamImport.Catalog());
		final Path target = LanguageRenamer.target(file, "VFRENCH");
		Files.writeString(target, "other");
		assertThrows(FileAlreadyExistsException.class, () -> renamer.rename(file, "VFRENCH"));
		assertEquals("other", Files.readString(target));
		Files.delete(target);
		Files.createDirectory(ExamFiles.output(target));
		assertThrows(FileAlreadyExistsException.class, () -> renamer.rename(file, "VFRENCH"));
		Files.delete(ExamFiles.output(target));
		Files.createDirectory(ExamFiles.output(file));
		Files.delete(alias);
		Files.writeString(alias, "replacement");
		assertThrows(IOException.class, () -> renamer.rename(file, "VFRENCH"));
		assertEquals("replacement", Files.readString(alias));
		assertTrue(Files.isDirectory(ExamFiles.output(file)));
		assertEquals("exam", Files.readString(file));
		assertFalse(Files.exists(target));
	}

	@Test
	void retainsCopyCheckmarksWhenReloadingTheOriginalSource() throws IOException {
		final Path source = Files.createDirectory(root.resolve("input"));
		final Path raw = Files.writeString(source.resolve("raw.pdf"), "exam");
		final Path dest = Files.createDirectory(root.resolve("output"));
		final var catalog = new ExamImport.Catalog();
		final var fields = ExamImport.parse("GIN_MATH_2024_SUMMER_VNONE_STATEMENT.pdf");
		final var sorted = new SortedList(source, dest, List.of(raw), catalog);
		ExamImport.copy(raw, dest, fields);
		sorted.record(raw, fields.relativePaths());
		final var renamer = new LanguageRenamer();
		final var file = renamer.scan(dest, catalog).get(0);
		renamer.rename(file, "VSPANISH, VFRENCH");
		final Path target = file.resolveSibling("GIN_MATH_2024_SUMMER_VSPANISH-VFRENCH_STATEMENT.pdf");
		assertTrue(Files.isRegularFile(target));
		catalog.renamed(file, target);
		assertTrue(catalog.languages().contains("VSPANISH"));
		assertFalse(catalog.languages().contains("VSPANISH,VFRENCH"));
		assertTrue(new SortedList(source, dest, List.of(raw), catalog).contains(raw));
	}
}
