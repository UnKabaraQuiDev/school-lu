package lu.kbra.school_lu.categorizer;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExamImportTest {
	@TempDir
	Path temp;

	@Test
	void recognizesJanuaryAndKeepsTheRetryAndLanguageMarkers() {
		var catalog = new ExamImport.Catalog();
		assertTrue(catalog.seasons().contains("SUMMER"));
		assertFalse(catalog.seasons().contains("JANUARY"));
		var last = ExamImport.parse("GEA_ALLEM_2024_SUMMER_VGERMAN_STATEMENT.pdf");
		for (String token : List.of("JANUARY", "janvier", "Januar", "jan", "janv")) {
			var file = temp.resolve("GEA/2024/ALLEM_écrit_" + token + "_repêchage_VGERMAN.pdf");
			var fields = ExamImport.suggest(file, catalog, last);
			assertEquals("GEA_ALLEM_2024_SUMMER_REP_VGERMAN_STATEMENT.pdf", fields.relativePath().getFileName().toString());
			assertEquals(fields, ExamImport.parse(fields.relativePath().getFileName().toString()));
		}
	}

	@Test
	void treatsAjouAsASubtypeAndDefaultsToSummerOnlyWhenSeasonIsAbsent() {
		var catalog = new ExamImport.Catalog();
		var last = ExamImport.parse("GEA_ALLEM_2024_SEPTEMBER_VGERMAN_STATEMENT.pdf");
		catalog.add(last);
		for (String token : List.of("AJOU", "ajo", "ajournement")) {
			var file = temp.resolve("GEA/2024/ALLEM_" + token + "_VGERMAN.pdf");
			var fields = ExamImport.suggest(file, catalog, last);
			assertEquals("GEA_ALLEM_2024_SUMMER_AJOU_VGERMAN_STATEMENT.pdf", fields.relativePath().getFileName().toString());
			assertEquals(fields, ExamImport.suggest(temp.resolve("GEA_ALLEM_2024_" + token + "_VGERMAN_STATEMENT.pdf"), catalog, last));
			var invalid = new ExamImport.Fields("GEA", "ALLEM", "2024", token, "", "", "VGERMAN", "STATEMENT");
			catalog.add(invalid);
			assertThrows(IllegalArgumentException.class, invalid::relativePath);
		}
		assertFalse(catalog.seasons().contains("AJO"));
		assertFalse(catalog.seasons().contains("AJOU"));
		for (String season : List.of("SUMMER", "SEPTEMBER")) {
			var fields = ExamImport.suggest(temp.resolve("ALLEM " + season + " AJOU.pdf"), catalog, last);
			assertEquals(season, fields.season());
			assertEquals("AJOU", fields.subtype());
		}
	}

	@Test
	void readsAndWritesBothRepositoryAndMenLuNames() {
		var existing = ExamImport.parse("CI_MATH1_2023_SUMMER_VENGLISH_STATEMENT.pdf");
		assertEquals(Path.of("CI/CI_MATH1/CI_MATH1_2023_SUMMER_VENGLISH_STATEMENT.pdf"), existing.relativePath());

		var options = new ExamImport.Fields(" cb ", "4lang_chino", "2024", "SEPT", "REP", "Partie pratique", "vfrench", "ORAL");
		Path relative = options.relativePath();
		assertEquals(Path.of("CB/CB_4LANG-CHINO/CB_4LANG-CHINO_2024_SEPT_REP_PARTIE-PRATIQUE_VFRENCH_ORAL.pdf"), relative);
		var parsed = ExamImport.parse(relative.getFileName().toString());
		assertEquals("4LANG-CHINO", parsed.subject());
		assertEquals("PARTIE-PRATIQUE", parsed.name());
		assertEquals("VFRENCH", parsed.language());
		assertEquals(relative, parsed.relativePath());
		assertEquals("AJOU", ExamImport.parse("CA_PHILO_2020_SEPTEMBER_AJOU_CORRIGE.pdf").subtype());
	}

	@Test
	void normalizesSubjectAndOptionalPart() {
		var expected = "CB_4LANG-CHINO_2024_SUMMER_AJOU_PART-A_VGERMAN_STATEMENT.pdf";
		for (String part : List.of("part a", "PART_A", "Part _ A", "PART-A")) {
			var fields = new ExamImport.Fields("CB", "4LANG CHINO", "2024", "SUMMER", "AJOU", part, "VGERMAN", "STATEMENT");
			assertEquals(expected, fields.relativePath().getFileName().toString());
			assertEquals("PART-A", fields.normalized().name());
		}
		assertEquals(expected, ExamImport.parse(expected.replace('-', '_')).relativePath().getFileName().toString());
	}

	@Test
	void copiesOneMultilingualFilePerSectionAndReadsItBack() throws IOException {
		var fields = new ExamImport.Fields("GIN,GIG", "MATH", "2024", "SUMMER", "REP", "Part A", " vfrench, VGERMAN ,vfrench", "STATEMENT");
		var source = Files.writeString(temp.resolve("raw.pdf"), "exam");
		ExamImport.copy(source, temp, fields);
		assertEquals(2, fields.relativePaths().size());
		for (String section : List.of("GIN", "GIG")) {
			String prefix = section + "_MATH";
			String filename = prefix + "_2024_SUMMER_REP_PART-A_VFRENCH-VGERMAN_STATEMENT.pdf";
			assertEquals("exam", Files.readString(temp.resolve(section).resolve(prefix).resolve(filename)));
			var parsed = ExamImport.parse(filename);
			assertEquals("VFRENCH,VGERMAN", parsed.language());
			assertEquals("PART-A", parsed.name());
			assertEquals(filename, parsed.relativePath().getFileName().toString());
		}
		for (String invalid : List.of("VFRENCH,", "VFRENCH,,VGERMAN", "VFRENCH,GERMAN", "VNONE,VGERMAN")) {
			assertThrows(IllegalArgumentException.class, () -> ExamImport.languageFilename(invalid));
		}
	}

	@Test
	void carriesLanguageBetweenDocumentsAndAppliesSubjectDefaults() {
		assertEquals("VENGLISH", ExamImport.languageForSubject("MATH", "", "VENGLISH"));
		assertEquals("VENGLISH", ExamImport.languageForSubject("PROGR", "VENGLISH", "VNONE"));
		assertEquals("VGERMAN", ExamImport.languageForSubject(" allem ", "VENGLISH", "VFRENCH"));
		assertEquals("VENGLISH", ExamImport.languageForSubject("ANGLA", "VFRENCH", "VGERMAN"));
		assertEquals("VFRENCH", ExamImport.languageForSubject("FRAN", "VGERMAN", ""));
		assertEquals("VFRENCH", ExamImport.languageForSubject("franc", "VNONE", "VGERMAN"));
		assertEquals("VSPANISH", ExamImport.languageForSubject("FRANCO", "VSPANISH", ""));
	}

	@Test
	void requiresLanguageForNewCopiesAndUnderstandsLegacyMarkers() {
		var legacy = ExamImport.parse("CI_MATH1_2023_SUMMER_STATEMENT.pdf");
		assertEquals("VNONE", legacy.language());
		assertEquals("CI_MATH1_2023_SUMMER_VNONE_STATEMENT.pdf", legacy.relativePath().getFileName().toString());
		assertEquals("VGERMAN", ExamImport.parse("CI_MATH1_2023_SUMMER_VD_STATEMENT.pdf").language());
		assertEquals("VFRENCH", ExamImport.parse("CI_MATH1_2023_SUMMER_VF_STATEMENT.pdf").language());
		for (String language : List.of("", "None", "V", "GERMAN", "V../ENGLISH")) {
			var fields = new ExamImport.Fields("GIN", "MATH", "2024", "SUMMER", "", "", language, "STATEMENT");
			assertThrows(IllegalArgumentException.class, fields::relativePaths);
		}
		var catalog = new ExamImport.Catalog();
		for (String language : List.of("VGERMAN", "VFRENCH", "VENGLISH", "VSPANISH", "VNONE")) {
			var fields = new ExamImport.Fields("GIN", "MATH", "2024", "SUMMER", "", "PART_ONE", language, "STATEMENT");
			assertEquals(fields, ExamImport.parse(fields.relativePath().getFileName().toString()));
			catalog.add(fields);
			assertTrue(catalog.languages().contains(language));
		}
		assertFalse(catalog.languages().contains("None"));
	}

	@Test
	void learnsCompletionChoicesAndSuggestsMetadataFromRawNames() throws IOException {
		var catalog = new ExamImport.Catalog();
		var existing = ExamImport.parse("CI_MATH1_2023_SUMMER_VENGLISH_STATEMENT.pdf");
		Files.createDirectories(temp.resolve(existing.relativePath().getParent()));
		Files.writeString(temp.resolve(existing.relativePath()), "PDF");
		catalog.read(temp);

		assertEquals(List.of("MATH1"), catalog.subjects("ci"));
		var suggested = ExamImport.suggest(temp.resolve("CI/2024/MATH1_écrit_juin_répêchage_VENGLISH.pdf"), catalog, null);
		assertEquals(Path.of("CI/CI_MATH1/CI_MATH1_2024_SUMMER_REP_VENGLISH_STATEMENT.pdf"), suggested.relativePath());
	}

	@Test
	void infersEachSubjectFromTheNewFilenameWithoutReusingThePreviousSubject() {
		var catalog = new ExamImport.Catalog();
		var last = new ExamImport.Fields("GIN,GIG", "ALLEM", "2024", "SUMMER", "", "", "VGERMAN", "STATEMENT");
		catalog.add(last);
		assertEquals("PROGR", ExamImport.suggest(temp.resolve("ESG_PROGR_GIN_ecrit_juin.pdf"), catalog, last).subject());
		assertEquals("BASDO", ExamImport.suggest(temp.resolve("ESG_GIN_BASDO_ecrit_automne.pdf"), catalog, last).subject());
		assertEquals("FRANC", ExamImport.suggest(temp.resolve("FRANC (Français)_GIG-GIN_écrit_juin.pdf"), catalog, last).subject());
		assertEquals("MATH1", ExamImport.suggest(temp.resolve("CI_MATH1_2023_SUMMER_VENGLISH_STATEMENT.pdf"), catalog, last).subject());
		assertEquals("", ExamImport.suggest(temp.resolve("scan_2024.pdf"), catalog, last).subject());
	}

	@Test
	void copiesOriginalAndHandlesIdenticalAndConflictingDestinations() throws IOException {
		Path source = temp.resolve("incoming.pdf");
		Files.writeString(source, "original PDF bytes");
		Path destination = temp.resolve("exams");
		var fields = ExamImport.parse("CI_MATH1_2023_SUMMER_VENGLISH_STATEMENT.pdf");

		assertEquals(ExamImport.CopyResult.COPIED, ExamImport.copy(source, destination, fields));
		Path target = destination.resolve(fields.relativePath());
		assertEquals(-1, Files.mismatch(source, target));
		assertEquals(ExamImport.CopyResult.ALREADY_PRESENT, ExamImport.copy(source, destination, fields));
		assertEquals(ExamImport.CopyResult.ALREADY_PRESENT, ExamImport.copy(target, destination, fields));
		Files.writeString(source, "different PDF bytes");
		assertThrows(IOException.class, () -> ExamImport.copy(source, destination, fields));
		assertEquals("original PDF bytes", Files.readString(target));
		assertEquals("different PDF bytes", Files.readString(source));
	}

	@Test
	void copiesOncePerSectionAndLearnsIndividualSubjects() throws IOException {
		Path source = Files.writeString(temp.resolve("raw.pdf"), "PDF");
		var fields = new ExamImport.Fields(" gin, GIG,GIN ", "math", "2024", "SUMMER", "", "", "VGERMAN", "STATEMENT");
		Path gin = Path.of("GIN/GIN_MATH/GIN_MATH_2024_SUMMER_VGERMAN_STATEMENT.pdf");
		Path gig = Path.of("GIG/GIG_MATH/GIG_MATH_2024_SUMMER_VGERMAN_STATEMENT.pdf");
		assertEquals(List.of(gin, gig), fields.relativePaths());
		assertEquals(ExamImport.CopyResult.COPIED, ExamImport.copy(source, temp, fields));
		assertEquals(-1, Files.mismatch(source, temp.resolve(gin)));
		assertEquals(-1, Files.mismatch(source, temp.resolve(gig)));
		assertEquals(ExamImport.CopyResult.ALREADY_PRESENT, ExamImport.copy(source, temp, fields));
		Files.delete(temp.resolve(gig));
		assertEquals(ExamImport.CopyResult.COPIED, ExamImport.copy(source, temp, fields));
		assertEquals(-1, Files.mismatch(source, temp.resolve(gig)));

		var catalog = new ExamImport.Catalog();
		catalog.add(fields);
		assertEquals(List.of("MATH"), catalog.subjects("GIN"));
		assertEquals(List.of("MATH"), catalog.subjects("GIG"));
		assertEquals(List.of("MATH"), catalog.subjects("GIN,GIG"));
		assertFalse(catalog.sections().contains("GIN,GIG"));
	}

	@Test
	void checksAllSectionsBeforeCopying() throws IOException {
		Path source = Files.writeString(temp.resolve("raw.pdf"), "PDF");
		var fields = new ExamImport.Fields("GIN,GIG", "MATH", "2024", "SUMMER", "", "", "VGERMAN", "STATEMENT");
		Path conflict = temp.resolve(fields.relativePaths().get(1));
		Files.createDirectories(conflict.getParent());
		Files.writeString(conflict, "other");
		assertThrows(IOException.class, () -> ExamImport.copy(source, temp, fields));
		assertEquals("other", Files.readString(conflict));
		for (String sections : List.of("GIN,", "GIN,,GIG", "GIN,../GIG")) {
			var invalid = new ExamImport.Fields(sections, "MATH", "2024", "SUMMER", "", "", "VGERMAN", "STATEMENT");
			assertThrows(IllegalArgumentException.class, () -> ExamImport.copy(source, temp, invalid));
		}
		assertFalse(Files.exists(temp.resolve("GIN")));
	}

	@Test
	void groupsIdenticalDocumentsBySectionSubjectAndYearAcrossExistingAndNewCopies() throws IOException {
		Path source = Files.writeString(temp.resolve("raw.pdf"), "same");
		Path root = Files.createDirectory(temp.resolve("exams"));
		Files.writeString(root.resolve("GIN_MATH_2023_SUMMER_STATEMENT.pdf"), "same");
		Files.writeString(root.resolve("GIN_MATH_2023_SEPTEMBER_STATEMENT.pdf"), "same");
		Files.writeString(root.resolve("GIN_PROGR_2023_SUMMER_STATEMENT.pdf"), "same");
		Files.writeString(root.resolve("GIG_MATH_2022_SUMMER_STATEMENT.pdf"), "diff");
		var catalog = new ExamImport.Catalog();
		catalog.read(root);
		assertEquals(4, catalog.uses(source, null).size());

		var fields = new ExamImport.Fields("GIN,GIG", "MATH", "2024", "SUMMER", "", "", "VGERMAN", "STATEMENT");
		ExamImport.copy(source, root, fields);
		for (Path relative : fields.relativePaths()) {
			catalog.index(root.resolve(relative));
		}
		var model = DocumentUsage.model(catalog.uses(source, fields));
		assertEquals(3, model.getRowCount());
		assertEquals(5, model.getColumnCount());
		assertEquals("2022", model.getColumnName(4));
		assertEquals("✗", model.getValueAt(0, 4));
		assertEquals(2, model.files(1, 3).size());
		var selected = new DocumentUsage.UsageModel(catalog.uses(source, fields), "2022");
		assertEquals("2022", selected.getColumnName(2));
		assertEquals("✗", selected.getValueAt(0, 2));
		assertEquals(root.resolve("GIG_MATH_2022_SUMMER_STATEMENT.pdf"), selected.files(0, 2).get(0).path());
		assertEquals("2024", model.getColumnName(2));
		assertEquals("2023", model.getColumnName(3));
		assertEquals("GIG", model.getValueAt(0, 0));
		assertEquals("✓", model.getValueAt(0, 2));
		assertEquals("", model.getValueAt(0, 3));
		assertEquals("GIN", model.getValueAt(1, 0));
		assertEquals("MATH", model.getValueAt(1, 1));
		assertEquals("✓", model.getValueAt(1, 2));
		assertEquals("✓", model.getValueAt(1, 3));
		assertEquals("PROGR", model.getValueAt(2, 1));
		assertEquals("", model.getValueAt(2, 2));
		assertEquals("✓", model.getValueAt(2, 3));
	}

	@Test
	void replacesConflictsOnlyWhenForcedAndDeletesOnlyTheChosenCopy() throws IOException {
		Path source = Files.writeString(temp.resolve("raw.pdf"), "incoming");
		Path root = Files.createDirectory(temp.resolve("exams"));
		var fields = new ExamImport.Fields("GIN,GIG", "MATH", "2024", "SUMMER", "", "", "VGERMAN", "STATEMENT");
		Path gin = root.resolve(fields.relativePaths().get(0));
		Path gig = root.resolve(fields.relativePaths().get(1));
		Files.createDirectories(gin.getParent());
		Files.writeString(gin, "old");
		Path key = Files.writeString(root.resolve("GIN_MATH_2024_SUMMER_VGERMAN_CORRIGE.pdf"), "key");
		var catalog = new ExamImport.Catalog();
		catalog.read(root);
		var conflicts = catalog.uses(source, fields);
		assertEquals(1, conflicts.size());
		assertFalse(conflicts.get(0).identical());
		assertEquals(gin, conflicts.get(0).path());
		assertThrows(IOException.class, () -> ExamImport.copy(source, root, fields, false));
		assertEquals("old", Files.readString(gin));
		assertEquals(ExamImport.CopyResult.COPIED, ExamImport.copy(source, root, fields, true));
		catalog.index(gin);
		catalog.index(gig);
		assertEquals(2, catalog.uses(source, fields).size());
		assertTrue(catalog.uses(source, fields).stream().allMatch(ExamImport.Use::identical));
		assertThrows(IOException.class, () -> catalog.delete(gin, gin));
		assertThrows(IOException.class, () -> catalog.delete(gin, source));
		catalog.delete(source, gin);
		assertFalse(Files.exists(gin));
		assertEquals(gig, catalog.uses(source, fields).get(0).path());
		assertEquals("incoming", Files.readString(gig));
		assertEquals("incoming", Files.readString(source));
		assertEquals("key", Files.readString(key));
	}

	@Test
	void skipsNestedDestinationAndRejectsDirectoryComponentsInMetadata() throws IOException {
		Path input = Files.createDirectories(temp.resolve("incoming"));
		Path destination = Files.createDirectories(input.resolve("organized"));
		Path source = Files.writeString(input.resolve("raw.PDF"), "PDF");
		Files.writeString(destination.resolve("already organized.pdf"), "PDF");
		assertEquals(List.of(source.toRealPath()), ExamImport.sources(input, destination));

		var invalid = new ExamImport.Fields("CI", "../MATH1", "2023", "SUMMER", "", "", "VGERMAN", "STATEMENT");
		assertThrows(IllegalArgumentException.class, invalid::relativePath);
	}
}
