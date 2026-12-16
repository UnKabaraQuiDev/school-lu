package lu.kbra.school_lu.generator;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import lu.kbra.school_lu.generator.FillExamsMain.Scope;

class FillExamsMainTest {
	@TempDir
	Path pages;
	Path root;
	Path data;
	Path exams;

	@BeforeEach
	void setup() throws IOException {
		root = Files.createDirectory(pages.resolve("exam-db"));
		data = pages.resolve("data");
		exams = Files.createDirectories(data.resolve("exams"));
		Files.createDirectory(root.resolve("all"));
		for (String name : new String[] { "all/index", "index", "section", "subject", "year" }) {
			Files.writeString(root.resolve(name + ".template.html"), "{{TABLE}}");
		}
		Files.writeString(root.resolve("exam.template.html"), "{{SECTION}} {{PART}} {{LINKS}} {{EXERCISES}} {{REUSE}}");
		Files.writeString(root.resolve("exercises.template.html"), "[{{EXERCISE_NUMBER}}:{{EXERCISE_TITLE}}]{{CONTENT}}");
		Files.writeString(root.resolve("exercise-image.template.html"), "{{IMG_ALT}} {{IMG_SRC}} {{BG_COLOR}}");
		Files.writeString(exams.resolve("db.csv"), """
				Section,Subject,Year,Season,Subtype,Name,Qualifier,Attachement,Source
				CB,MATH-1,2024,JANUARY,REP,PART-A_VFRENCH-VGERMAN,DATA,exams/files.zip,
				CB,MATH-1,2024,JANUARY,REP,PART-A_VFRENCH-VGERMAN,STATEMENT,"exams/a,b&c.pdf",
				CB,MATH-1,2024,JANUARY,REP,PART-A_VFRENCH-VGERMAN,STATEMENT,exams/second.pdf,
				CA,MATH,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/source.pdf,
				CC,MATH,2024,SUMMER,NORMAL,VNONE,SOLUTION,exams/sibling.pdf,
				CD,MATH,2025,SUMMER,NORMAL,VNONE,ORAL,exams/oral.pdf,
				""");
		Files.writeString(exams.resolve("exercises.csv"),
				"""
						Section,Subject,Year,Season,Subtype,Name,Qualifier,Source,Exercise Index,Alternative Index,Attachment,SourceExam
						CA,MATH,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/source.pdf,1,,exams/a.webp,
						CB,MATH-1,2024,JANUARY,REP,PART-A_VFRENCH-VGERMAN,SOLUTION,exams/key.pdf,10,2,exams/s2.webp,
						CB,MATH-1,2024,JANUARY,REP,PART-A_VFRENCH-VGERMAN,STATEMENT,exams/q.pdf,10,,exams/q&1.webp,CA:MATH:2024:SUMMER:NORMAL:VNONE:STATEMENT
						CB,MATH-1,2024,JANUARY,REP,PART-A_VFRENCH-VGERMAN,SOLUTION,exams/key.pdf,10,1,exams/s1.webp,
						CB,MATH-1,2024,JANUARY,REP,PART-A_VFRENCH-VGERMAN,STATEMENT,exams/q.pdf,2,0,exams/q2.webp,
						CC,MATH,2024,SUMMER,NORMAL,VNONE,SOLUTION,exams/sibling.pdf,3,,exams/q.webp,CA:MATH:2024:SUMMER:NORMAL:VNONE:STATEMENT
						""");
	}

	private String page(String dir) throws IOException {
		return Files.readString(root.resolve(dir).resolve("index.html"));
	}

	@Test
	void generatesAllLevelsAndOnlyLinksAvailableExercises() throws IOException {
		FillExamsMain.main(new String[] { "--pages-root", pages.toString() });
		assertTrue(page("").indexOf("CA/") < page("").indexOf("CB/"));
		assertTrue(page("CB").contains("MATH-1/"));
		assertTrue(page("CB/MATH-1").contains("2024/JANUARY_REP_PART-A_VFRENCH-VGERMAN"));
		assertTrue(page("CB/MATH-1/2024").contains("href=\"JANUARY_REP_PART-A_VFRENCH-VGERMAN/\""));
		assertFalse(page("CD/MATH/2025").contains("SUMMER_NORMAL_VNONE"));
		String all = page("all");
		assertTrue(all.contains("../CB/MATH-1/2024/JANUARY_REP_PART-A_VFRENCH-VGERMAN/"));
		assertTrue(all.contains("a,b&amp;c.pdf"));
		assertTrue(all.indexOf("second.pdf") < all.indexOf("files.zip"));
		assertTrue(all.contains("data-i18n=\"oral\""));
	}

	@Test
	void rendersAccessibleFlagsAndFallsBackToTextForUnmappedLanguages() throws IOException {
		assertEquals("<span role=\"img\" title=\"English\" aria-label=\"English\">🇬🇧</span> UNKNOWN",
				PageHtml.languageFlags("VENGLISH-VUNKNOWN"));
		FillExamsMain.generate(pages, data, Scope.FULL);
		for (String dir : new String[] { "all", "CB/MATH-1", "CB/MATH-1/2024" }) {
			String html = page(dir);
			assertTrue(html.contains("<span role=\"img\" title=\"French\" aria-label=\"French\">🇫🇷</span> "
					+ "<span role=\"img\" title=\"German\" aria-label=\"German\">🇩🇪</span>"));
			assertFalse(html.contains(">VFRENCH-VGERMAN</td>"));
		}
		assertTrue(page("CA/MATH").contains(">NONE</td>"));
	}

	@Test
	void groupsImagesAndShowsTheWholeReuseGroup() throws IOException {
		FillExamsMain.generate(pages, data, Scope.EXAM);
		String html = page("CB/MATH-1/2024/JANUARY_REP_PART-A_VFRENCH-VGERMAN");
		assertTrue(html.contains("[2:2]"));
		assertTrue(html.indexOf("[2:2]") < html.indexOf("[10:10]"));
		assertTrue(html.contains("/data/exams/q&amp;1.webp"));
		assertTrue(html.indexOf("q&amp;1.webp") < html.indexOf("s1.webp"));
		assertTrue(html.indexOf("s1.webp") < html.indexOf("s2.webp"));
		assertEquals(html.indexOf("key.pdf"), html.lastIndexOf("key.pdf"));
		assertTrue(html.contains("../../../../CA/MATH/2024/SUMMER_NORMAL_VNONE/"));
		assertTrue(html.contains("../../../../CC/MATH/2024/SUMMER_NORMAL_VNONE/"));
		assertEquals(3, html.split("✅", -1).length - 1);
		assertFalse(Files.exists(root.resolve("index.html")));
	}

	@Test
	void cleansOnlyStaleIndexesDuringFullBuilds() throws IOException {
		Path dir = Files.createDirectories(root.resolve("OLD/TEST"));
		Path stale = Files.writeString(dir.resolve("index.html"), "old");
		Path other = Files.writeString(root.resolve("custom.html"), "keep");
		FillExamsMain.Index.main(new String[] { "--pages-root", pages.toString(), "--repo-root", data.toString() });
		assertTrue(Files.exists(stale));
		FillExamsMain.generate(pages, data, Scope.FULL);
		assertFalse(Files.exists(dir));
		assertEquals("keep", Files.readString(other));
		assertTrue(Files.exists(root.resolve("index.template.html")));
	}

	@Test
	void refusesBadInputBeforeReplacingExistingPages() throws IOException {
		Path index = Files.writeString(root.resolve("index.html"), "original");
		Path db = exams.resolve("db.csv");
		String csv = Files.readString(db);
		Files.writeString(db, csv.replace("MATH-1", "../outside"));
		assertThrows(IllegalArgumentException.class, () -> FillExamsMain.generate(pages, data, Scope.FULL));
		Files.writeString(db, csv.replace("VFRENCH-VGERMAN", "NONE"));
		assertThrows(IllegalArgumentException.class, () -> FillExamsMain.generate(pages, data, Scope.FULL));
		Files.writeString(db, "Section,Year\n");
		assertThrows(IOException.class, () -> FillExamsMain.generate(pages, data, Scope.FULL));
		assertEquals("original", Files.readString(index));
	}

	@Test
	void refusesOutputDirectorySymlinks() throws IOException {
		Files.createSymbolicLink(root.resolve("CB"), data);
		assertThrows(IOException.class, () -> FillExamsMain.generate(pages, data, Scope.FULL));
		assertFalse(Files.exists(data.resolve("index.html")));
	}
}
