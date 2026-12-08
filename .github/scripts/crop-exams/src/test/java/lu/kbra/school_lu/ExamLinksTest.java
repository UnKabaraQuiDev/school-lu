package lu.kbra.school_lu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ExamLinksTest {
    @TempDir Path temp;

    @Test
    void discoversLinkedDirectoriesAndPdfFilesWithoutFollowingLoops() throws IOException {
        Path exams = Files.createDirectory(temp.resolve("exams"));
        Path original = Files.createDirectory(temp.resolve("original"));
        Files.writeString(original.resolve("source.pdf"), "pdf");
        link(original.resolve("loop"), Path.of("."));
        link(original.resolve("alias.PDF"), Path.of("source.pdf"));
        link(original.resolve("missing.pdf"), Path.of("absent.pdf"));
        link(exams.resolve("linked"), original);

        assertEquals(List.of(exams.resolve("linked/alias.PDF"), exams.resolve("linked/source.pdf")),
                ExamFiles.pdfs(exams));
    }

    @Test
    void createsMissingCropDirectoryBehindLinkAndSharesIndexWithOriginal() throws IOException {
        Path original = Files.writeString(temp.resolve("original.pdf"), "pdf");
        Path alias = temp.resolve("alias.pdf");
        link(alias, original.getFileName());
        Path linkedDirectory = ExamFiles.output(alias);
        Path output = ExamFiles.output(original);
        link(linkedDirectory, output.getFileName());

        var box = new Box(1, "Question 1", new Rect(10, 20, 100, 50), List.of(), List.of());
        assertEquals(output, ExamFiles.directoryLocation(linkedDirectory));
        CropExport.save(alias, List.of(box), false, true);

        assertTrue(Files.isSymbolicLink(linkedDirectory));
        assertTrue(Files.isSymbolicLink(alias));
        assertEquals(List.of(box), ExamFiles.readBoxes(original));
        assertEquals(List.of(box), ExamFiles.readBoxes(alias));
    }

    private static void link(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException ex) {
            assumeTrue(false, "Symbolic links are unavailable");
        }
    }
}
