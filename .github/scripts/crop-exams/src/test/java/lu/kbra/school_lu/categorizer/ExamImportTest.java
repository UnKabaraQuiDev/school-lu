package lu.kbra.school_lu.categorizer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import lu.kbra.school_lu.categorizer.ExamImport;

import static org.junit.jupiter.api.Assertions.*;

class ExamImportTest {
    @TempDir Path temp;

    @Test
    void readsAndWritesBothRepositoryAndMenLuNames() {
        var existing = ExamImport.parse("CI_MATH1_2023_SUMMER_ENONCE.pdf");
        assertEquals(Path.of("CI/CI_MATH1/CI_MATH1_2023_SUMMER_ENONCE.pdf"), existing.relativePath());

        var options = new ExamImport.Fields(" cb ", "4lang_chino", "2024", "SEPT", "REP",
                "Partie pratique", "VF", "ORAL");
        Path relative = options.relativePath();
        assertEquals(Path.of("CB/CB_4LANG_CHINO/CB_4LANG_CHINO_2024_SEPT_REP_PARTIE_PRATIQUE_VF_ORAL.pdf"), relative);
        var parsed = ExamImport.parse(relative.getFileName().toString());
        assertEquals("4LANG_CHINO", parsed.subject());
        assertEquals("PARTIE_PRATIQUE", parsed.name());
        assertEquals("VF", parsed.version());
        assertEquals(relative, parsed.relativePath());
        assertEquals("AJOU", ExamImport.parse("CA_PHILO_2020_SEPTEMBER_AJOU_CORRIGE.pdf").subtype());
    }

    @Test
    void learnsCompletionChoicesAndSuggestsMetadataFromRawNames() throws IOException {
        var catalog = new ExamImport.Catalog();
        var existing = ExamImport.parse("CI_MATH1_2023_SUMMER_ENONCE.pdf");
        Files.createDirectories(temp.resolve(existing.relativePath().getParent()));
        Files.writeString(temp.resolve(existing.relativePath()), "PDF");
        catalog.read(temp);

        assertEquals(List.of("MATH1"), catalog.subjects("ci"));
        var suggested = ExamImport.suggest(temp.resolve("CI/2024/MATH1_écrit_juin_répêchage.pdf"), catalog, null);
        assertEquals(Path.of("CI/CI_MATH1/CI_MATH1_2024_SUMMER_REP_ENONCE.pdf"), suggested.relativePath());
    }

    @Test
    void copiesOriginalAndHandlesIdenticalAndConflictingDestinations() throws IOException {
        Path source = temp.resolve("incoming.pdf");
        Files.writeString(source, "original PDF bytes");
        Path destination = temp.resolve("exams");
        var fields = ExamImport.parse("CI_MATH1_2023_SUMMER_ENONCE.pdf");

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
    void skipsNestedDestinationAndRejectsDirectoryComponentsInMetadata() throws IOException {
        Path input = Files.createDirectories(temp.resolve("incoming"));
        Path destination = Files.createDirectories(input.resolve("organized"));
        Path source = Files.writeString(input.resolve("raw.PDF"), "PDF");
        Files.writeString(destination.resolve("already organized.pdf"), "PDF");
        assertEquals(List.of(source.toRealPath()), ExamImport.sources(input, destination));

        var invalid = new ExamImport.Fields("CI", "../MATH1", "2023", "SUMMER", "", "", "", "ENONCE");
        assertThrows(IllegalArgumentException.class, invalid::relativePath);
    }
}
