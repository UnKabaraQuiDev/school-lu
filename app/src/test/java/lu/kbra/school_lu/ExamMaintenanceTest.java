package lu.kbra.school_lu;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ExamMaintenanceTest {
    @TempDir Path temp;

    @Test
    void extractsSelectedPdfTypesAndKeepsExistingFiles() throws IOException {
        Path exams = Files.createDirectory(temp.resolve("exams"));
        Path subject = Files.createDirectory(exams.resolve("subject"));
        Path conflict = Files.writeString(subject.resolve("exam_CORRIGE.pdf"), "existing");
        Files.writeString(subject.resolve("exam_ORAL.pdf"), "same oral");
        try (var zip = new ZipOutputStream(Files.newOutputStream(subject.resolve("exam.zip")))) {
            add(zip, "../../exam_ENONCE.pdf", "question");
            add(zip, "sub/exam_CORRIGE.pdf", "different");
            add(zip, "sub/exam_ORAL.pdf", "same oral");
            add(zip, "exam_DATA.pdf", "not an eligible suffix");
        }
        Files.writeString(subject.resolve("invalid.zip"), "invalid archive");

        assertEquals(1, ExtractPdfFromZipsMain.run(exams));
        assertEquals("question", Files.readString(subject.resolve("exam_ENONCE.pdf")));
        assertEquals("existing", Files.readString(conflict));
        assertEquals("same oral", Files.readString(subject.resolve("exam_ORAL.pdf")));
        assertFalse(Files.exists(subject.resolve("exam_DATA.pdf")));
        assertFalse(Files.exists(temp.resolve("exam_ENONCE.pdf")));
        try (var files = Files.list(subject)) {
            assertFalse(files.anyMatch(path -> path.getFileName().toString().startsWith(".exam-extract-")));
        }
    }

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

    private static void add(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
