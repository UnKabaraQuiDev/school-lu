package lu.kbra.school_lu.extractpdf;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExtractPdfFromZipsTest {
	@TempDir
	Path temp;

	@Test
	void extractsSelectedPdfTypesAndKeepsExistingFiles() throws IOException {
		Path exams = Files.createDirectory(temp.resolve("exams"));
		Path subject = Files.createDirectory(exams.resolve("subject"));
		Path conflict = Files.writeString(subject.resolve("exam_VNONE_CORRIGE.pdf"), "existing");
		Files.writeString(subject.resolve("exam_VNONE_ORAL.pdf"), "same oral");
		try (var zip = new ZipOutputStream(Files.newOutputStream(subject.resolve("exam.zip")))) {
			add(zip, "../../exam_STATEMENT.pdf", "question");
			add(zip, "sub/exam_CORRIGE.pdf", "different");
			add(zip, "sub/exam_ORAL.pdf", "same oral");
			add(zip, "exam_DATA.pdf", "not an eligible suffix");
		}
		Files.writeString(subject.resolve("invalid.zip"), "invalid archive");

		assertEquals(1, ExtractPdfFromZipsMain.run(exams));
		assertEquals("question", Files.readString(subject.resolve("exam_VNONE_STATEMENT.pdf")));
		assertEquals("existing", Files.readString(conflict));
		assertEquals("same oral", Files.readString(subject.resolve("exam_VNONE_ORAL.pdf")));
		assertFalse(Files.exists(subject.resolve("exam_VNONE_DATA.pdf")));
		assertFalse(Files.exists(temp.resolve("exam_VNONE_STATEMENT.pdf")));
		try (var files = Files.list(subject)) {
			assertFalse(files.anyMatch(path -> path.getFileName().toString().startsWith(".exam-extract-")));
		}
	}

	private static void add(ZipOutputStream zip, String name, String content) throws IOException {
		zip.putNextEntry(new ZipEntry(name));
		zip.write(content.getBytes(StandardCharsets.UTF_8));
		zip.closeEntry();
	}
}
