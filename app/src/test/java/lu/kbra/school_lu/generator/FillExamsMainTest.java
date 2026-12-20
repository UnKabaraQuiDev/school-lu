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
		Files.writeString(root.resolve("coverage.template.html"), "{{TITLE}} {{SECTIONS}} {{YEARS}} <table>{{TABLE}}</table>");
		Files.writeString(root.resolve("exam.template.html"), "{{SECTION}} {{PART}} {{LINKS}} {{EXERCISES}} {{REUSE}}");
		Files.writeString(root.resolve("exercises.template.html"), "[{{EXERCISE_NUMBER}}:{{EXERCISE_TITLE}}]{{CONTENT}}");
		Files.writeString(root.resolve("exercise-image.template.html"), "{{IMG_ALT}} {{IMG_SRC}} {{DOCUMENT}}");
		Files.writeString(exams.resolve("db.csv"), """
				Section,Subject,Year,Season,Subtype,Name,Qualifier,Attachement,Source
				CB,MATH-1,2024,SUMMER,REP,PART-A_VFRENCH-VGERMAN,DATA,exams/files.zip,
				CB,MATH-1,2024,SUMMER,REP,PART-A_VFRENCH-VGERMAN,STATEMENT,"exams/a,b&c.pdf",
				CB,MATH-1,2024,SUMMER,REP,PART-A_VFRENCH-VGERMAN,STATEMENT,exams/second.pdf,
				CA,MATH,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/source.pdf,
				CC,MATH,2024,SUMMER,NORMAL,VNONE,SOLUTION,exams/sibling.pdf,
				CD,MATH,2025,SUMMER,NORMAL,VNONE,ORAL,exams/oral.pdf,
				""");
		Files.writeString(exams.resolve("exercises.csv"),
				"""
						Section,Subject,Year,Season,Subtype,Name,Qualifier,Source,Exercise Index,Alternative Index,Attachment,SourceExam
						CA,MATH,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/source.pdf,1,,exams/a.webp,
						CB,MATH-1,2024,SUMMER,REP,PART-A_VFRENCH-VGERMAN,SOLUTION,exams/key.pdf,10,2,exams/s2.webp,
						CB,MATH-1,2024,SUMMER,REP,PART-A_VFRENCH-VGERMAN,STATEMENT,exams/q.pdf,10,,exams/q&1.webp,CA:MATH:2024:SUMMER:NORMAL:VNONE:STATEMENT
						CB,MATH-1,2024,SUMMER,REP,PART-A_VFRENCH-VGERMAN,SOLUTION,exams/key.pdf,10,1,exams/s1.webp,
						CB,MATH-1,2024,SUMMER,REP,PART-A_VFRENCH-VGERMAN,STATEMENT,exams/q.pdf,2,0,exams/q2.webp,
						CC,MATH,2024,SUMMER,NORMAL,VNONE,SOLUTION,exams/sibling.pdf,3,,exams/q.webp,CA:MATH:2024:SUMMER:NORMAL:VNONE:STATEMENT
						""");
	}

	private String page(String dir) throws IOException {
		return Files.readString(root.resolve(dir).resolve("index.html"));
	}

	@Test
	void splitsSectionIndexIntoSortedColumnsWithOneCalendarLink() throws IOException {
		Files.writeString(exams.resolve("db.csv"), """
				Section,Subject,Year,Season,Subtype,Name,Qualifier,Attachement,Source
				GSO,MATH,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/a.pdf,
				CB,MATH,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/b.pdf,
				GA3D,MATH,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/c.pdf,
				CB,PHYSI,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/d.pdf,
				CA,MATH,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/e.pdf,
				""");
		FillExamsMain.generate(pages, data, Scope.INDEX);
		String html = page("");
		assertEquals(1, html.split("href=\"calendar/\"", -1).length - 1);
		assertEquals(1, html.split("href=\"CB/\"", -1).length - 1);
		int previous = -1;
		for (String token : new String[] { "C*</th>", "CA/", "CB/", "G*</th>", "GA3D/", "GSO/" }) {
			assertTrue(html.indexOf(token) > previous, token);
			previous = html.indexOf(token);
		}
	}

	@Test
	void generatesDatedHeadersAndDailyCalendarsWithoutDuplicateAttachments() throws IOException {
		Files.writeString(exams.resolve("db.csv"), """
				Section,Subject,Year,Season,Subtype,Name,Language,Qualifier,Attachement,Source,Date
				CA,MATH,2024,SUMMER,NORMAL,,VNONE,STATEMENT,exams/source.pdf,,2024-06-07
				CA,MATH,2024,SUMMER,NORMAL,,VNONE,SOLUTION,exams/key.pdf,,2024-06-07
				CA,MATH,2024,SUMMER,REP,,VNONE,STATEMENT,exams/rep.pdf,,2024-06-11
				CB,FRANC,2024,SUMMER,NORMAL,,VFRENCH,STATEMENT,exams/other.pdf,,2024-06-07
				CC,MATH,2024,SUMMER,NORMAL,,VNONE,SOLUTION,exams/sibling.pdf,,
				""");
		Files.writeString(root.resolve("exam.template.html"), "<header><h1>Exam</h1></header>{{LINKS}}{{EXERCISES}}{{REUSE}}");
		FillExamsMain.generate(pages, data, Scope.FULL);
		String calendar = page("calendar");
		assertEquals(1, calendar.split("<table ", -1).length - 1);
		assertEquals(2, calendar.split("<td class=\"scheduled\">", -1).length - 1);
		String seventh = calendar.substring(calendar.indexOf("2024-06-07")).split("</td>", 2)[0];
		assertEquals(2, seventh.split("<li>", -1).length - 1);
		assertTrue(seventh.contains("CA · MATH"));
		assertTrue(seventh.contains("CB · FRANC"));
		assertFalse(seventh.contains("SUMMER · REP"));
		assertEquals(3, calendar.split("<li>", -1).length - 1);
		assertTrue(calendar.indexOf("2024-06-07") < calendar.indexOf("2024-06-11"));
		assertTrue(calendar.contains("Friday"));
		assertTrue(calendar.contains("data-rel=\"../\""));
		assertTrue(page("CA/calendar").contains("data-rel=\"../../\""));
		assertTrue(page("CA/calendar").contains("data-suffix=\" · CA\""));
		assertTrue(calendar.contains("data-i18n=\"allSections\""));
		assertTrue(calendar.contains("CB · FRANC"));
		assertTrue(calendar.contains("/exam-db/CA/MATH/2024/#CA-MATH-2024-SUMMER_NORMAL_VNONE"));
		assertTrue(page("CA/MATH/2024").contains("id=\"CA-MATH-2024-SUMMER_NORMAL_VNONE\""));
		assertTrue(page("CA/calendar").contains("SUMMER · REP"));
		assertFalse(page("CA/calendar").contains("CB · FRANC"));
		assertTrue(page("CC/calendar").contains("No exam dates"));
		assertTrue(page("CA").contains("href=\"calendar/\""));
		assertTrue(page("").contains("href=\"calendar/\""));
		String detail = page("CA/MATH/2024/SUMMER_NORMAL_VNONE");
		assertTrue(detail.substring(0, detail.indexOf("</header>")).contains("2024-06-07"));
		assertFalse(detail.contains("2024-06-11"));
		assertTrue(page("all").contains(">Date</th>"));
		assertTrue(page("CA/MATH").contains("2024-06-11"));
		Files.delete(exams.resolve("exercises.csv"));
		Files.delete(root.resolve("calendar/index.html"));
		FillExamsMain.generate(pages, data, Scope.CALENDAR);
		assertEquals(calendar, page("calendar"));
	}

	@Test
	void calendarsAlignFourFiveAndSixWeekMonthsAndKeepYearsSeparate() throws IOException {
		Files.writeString(exams.resolve("db.csv"), """
				Section,Subject,Year,Season,Subtype,Name,Language,Qualifier,Attachement,Source,Date
				CA,MATH,2024,SEPTEMBER,NORMAL,,VNONE,STATEMENT,exams/last.pdf,,2024-09-30
				CA,MATH,2024,SUMMER,NORMAL,,VNONE,STATEMENT,exams/leap.pdf,,2024-02-29
				CA,MATH,2021,SUMMER,NORMAL,,VNONE,STATEMENT,exams/first.pdf,,2021-02-01
				""");
		FillExamsMain.generate(pages, data, Scope.CALENDAR);
		for (String dir : new String[] { "calendar", "CA/calendar" }) {
			String html = page(dir);
			assertEquals(1, html.split("id=\"year-2024\"", -1).length - 1);
			assertTrue(html.contains("href=\"#year-2021\""));
			assertTrue(html.contains(">Monday</th><th scope=\"col\">Tuesday</th>"));
			String[] months = html.split("<tbody>");
			assertEquals(4, months.length);
			for (int i = 1; i <= 3; i++) {
				String table = months[i].split("</tbody>", 2)[0];
				assertEquals(i + 3, table.split("<tr>", -1).length - 1);
				for (String row : table.strip().split("</tr>")) {
					assertEquals(7, row.split("<td", -1).length - 1);
				}
			}
			assertTrue(months[1].strip().startsWith("<tr><td class=\"scheduled\"><time datetime=\"2021-02-01\">1</time>"));
			assertTrue(months[2].contains("datetime=\"2024-02-29\">29</time><ul>"));
			assertTrue(
					months[3].strip().startsWith("<tr>" + "<td class=\"outside\"></td>".repeat(6) + "<td><time datetime=\"2024-09-01\""));
			assertTrue(months[3].contains("<tr><td class=\"scheduled\"><time datetime=\"2024-09-30\""));
		}
	}

	@Test
	void oldIndexesKeepUndatedHeadersAndEmptyCalendars() throws IOException {
		Files.writeString(root.resolve("exam.template.html"), "<header>{{DATE}}</header>{{LINKS}}{{EXERCISES}}{{REUSE}}");
		FillExamsMain.generate(pages, data, Scope.FULL);
		assertTrue(page("CA/MATH/2024/SUMMER_NORMAL_VNONE").contains("<header></header>"));
		assertTrue(page("calendar").contains("No exam dates"));
	}

	@Test
	void separateLanguageColumnPreservesListingAndExerciseLinks() throws IOException {
		Path db = exams.resolve("db.csv");
		String legacy = Files.readString(db);
		FillExamsMain.generate(pages, data, Scope.FULL);
		String listing = page("all");
		String split = legacy.replace("Name,Qualifier", "Name,Language,Qualifier")
				.replace("PART-A_VFRENCH-VGERMAN", "PART-A,VFRENCH-VGERMAN")
				.replace(",VNONE,", ",,VNONE,");
		Files.writeString(db, split);
		FillExamsMain.generate(pages, data, Scope.FULL);
		assertEquals(listing, page("all"));
		Files.writeString(db, split.replace(",VNONE,", ",NONE,"));
		assertThrows(IllegalArgumentException.class, () -> FillExamsMain.generate(pages, data, Scope.FULL));
	}

	@Test
	void placesAjouInRowsWithLinksToExamPagesAndOriginalFiles() throws IOException {
		Files.writeString(exams.resolve("db.csv"), """
				CA,MATH,2024,SUMMER,AJOU,VFRENCH,STATEMENT,exams/ajou.pdf,
				CA,MATH,2024,SUMMER,REP,AJOU_VFRENCH,STATEMENT,exams/ajou-rep.pdf,
				CA,OTHER,2000,EXERCICES,NORMAL,VNONE,STATEMENT,exams/ignore.pdf,
				CA,OTHER,2001,AJOU,NORMAL,VNONE,STATEMENT,exams/ignore.pdf,
				""", java.nio.file.StandardOpenOption.APPEND);
		FillExamsMain.generate(pages, data, Scope.FULL);
		String ca = page("CA/all");
		assertFalse(ca.contains("2000"));
		assertFalse(ca.contains("2001"));
		assertFalse(ca.contains("OTHER"));
		assertTrue(ca.contains("id=\"year-2024\" colspan=\"4\""));
		assertTrue(ca.contains("colspan=\"2\">SUMMER</th><th scope=\"colgroup\" colspan=\"2\">SEPTEMBER</th>"));
		assertFalse(ca.contains("scope=\"col\">AJOU</th>"));
		String row = coverageRow(ca, "AJOU", "STATEMENT");
		assertEquals(1, ca.split("class=\"file-name\">AJOU</span>", -1).length - 1);
		assertTrue(row.contains("href=\"/exam-db/CA/MATH/2024/SUMMER_AJOU_VFRENCH/\""));
		assertTrue(row.contains("href=\"/exam-db/CA/MATH/2024/SUMMER_REP_AJOU_VFRENCH/\""));
		assertTrue(row.contains("href=\"/data/exams/ajou.pdf\""));
		assertTrue(row.contains("href=\"/data/exams/ajou-rep.pdf\""));
		assertTrue(row.contains("class=\"exam-link\""));
		assertTrue(row.contains("class=\"file-link\""));
		assertTrue(row.contains("class=\"exam-link\" target=\"_blank\" rel=\"noopener\""));
		assertTrue(row.contains("class=\"file-link\" target=\"_blank\" rel=\"noopener\""));
		assertFalse(row.contains("aria-label=\"Missing\""));
		assertTrue(Files.isRegularFile(root.resolve("CA/MATH/2024/SUMMER_AJOU_VFRENCH/index.html")));
	}

	@Test
	void distinguishesOptionalAttachmentsFromMissingRequirements() throws IOException {
		Files.writeString(root.resolve("requirements.properties"), """
				DEFAULT=STATEMENT,SOLUTION
				DEFAULT.REP=
				CA_MATH=STATEMENT,DATA
				CA_MATH.REP=DATA
				CA_MATH.AJOU=SOLUTION
				""");
		Files.writeString(exams.resolve("db.csv"), """
				Section,Subject,Year,Season,Subtype,Name,Qualifier,Attachement,Source
				CA,MATH,2024,SUMMER,NORMAL,VNONE,STATEMENT,exams/source.pdf,
				CA,MATH,2024,SUMMER,REP,VNONE,ORAL,exams/oral.pdf,
				CA,MATH,2024,SUMMER,AJOU,VNONE,STATEMENT,exams/ajou.pdf,
				""");
		FillExamsMain.generate(pages, data, Scope.COVERAGE);
		for (String dir : new String[] { "coverage", "CA/all" }) {
			String html = page(dir);
			assertEquals(4, coverageRow(html, "", "DATA").split("aria-label=\"Missing\"", -1).length - 1);
			assertEquals(2, coverageRow(html, "AJOU", "SOLUTION").split("aria-label=\"Missing\"", -1).length - 1);
			assertFalse(coverageRow(html, "", "ORAL").contains("aria-label=\"Missing\""));
			assertFalse(coverageRow(html, "AJOU", "STATEMENT").contains("aria-label=\"Missing\""));
			assertTrue(html.contains("href=\"/data/exams/oral.pdf\""));
			assertTrue(html.contains("href=\"/data/exams/ajou.pdf\""));
		}
	}

	@Test
	void usesNamedRequirementsAndKeepsLanguageVersionsAccessible() throws IOException {
		Files.writeString(root.resolve("requirements.properties"), """
				[DOCUMENT]
				DEFAULT=STATEMENT,CORRECTION
				CB_MATH-1.PART-A=STATEMENT,DATA
				""");
		Files.writeString(exams.resolve("db.csv"), """
				CB,MATH-1,2024,SUMMER,REP,PART-A_VENGLISH,STATEMENT,exams/english.pdf,
				""", java.nio.file.StandardOpenOption.APPEND);
		FillExamsMain.generate(pages, data, Scope.FULL);
		String cb = page("CB/all");
		String row = coverageRow(cb, "PART-A", "STATEMENT");
		assertTrue(row.contains("href=\"/exam-db/CB/MATH-1/2024/SUMMER_REP_PART-A_VENGLISH/\""));
		assertTrue(row.contains("href=\"/exam-db/CB/MATH-1/2024/SUMMER_REP_PART-A_VFRENCH-VGERMAN/\""));
		assertTrue(row.contains("href=\"/data/exams/a,b&amp;c.pdf\""));
		assertTrue(row.contains("href=\"/data/exams/english.pdf\""));
		assertEquals(3, row.split("class=\"coverage-actions\"", -1).length - 1);
		assertTrue(row.contains("🇬🇧"));
		assertTrue(row.contains("🇫🇷"));
		assertTrue(row.contains("🇩🇪"));
		assertFalse(row.contains("✓"));
		assertFalse(cb.contains("class=\"file-name\"></span>"));
		assertTrue(coverageRow(cb, "PART-A", "DATA").contains("aria-label=\"Missing\""));
	}

	private static String coverageRow(String html, String name, String type) {
		String heading = "<th class=\"file\" scope=\"row\"><span class=\"file-name\">" + name + "</span><span class=\"file-type\">" + type
				+ "</span></th>";
		int start = html.indexOf(heading);
		assertTrue(start >= 0, "Missing coverage row " + name + " " + type);
		return html.substring(start, html.indexOf("</tr>", start));
	}

	@Test
	void rejectsUnknownFileTypesInRequirements() throws IOException {
		Files.writeString(root.resolve("requirements.properties"), "CI_FRANC=STATEMENT,TYPO");
		assertThrows(IllegalArgumentException.class, () -> FillExamsMain.generate(pages, data, Scope.COVERAGE));
		assertFalse(Files.exists(root.resolve("coverage/index.html")));
	}

	@Test
	void generatesAllLevelsAndPagesForExamsWithoutCrops() throws IOException {
		FillExamsMain.main(new String[] { "--pages-root", pages.toString() });
		assertTrue(page("").indexOf("CA/") < page("").indexOf("CB/"));
		assertTrue(page("CB").contains("MATH-1/"));
		assertTrue(page("CB/MATH-1").contains("2024/SUMMER_REP_PART-A_VFRENCH-VGERMAN"));
		assertTrue(page("CB/MATH-1/2024").contains("href=\"SUMMER_REP_PART-A_VFRENCH-VGERMAN/\""));
		assertTrue(page("CD/MATH/2025").contains("href=\"SUMMER_NORMAL_VNONE/\""));
		assertTrue(page("CD/MATH/2025/SUMMER_NORMAL_VNONE").contains("/data/exams/oral.pdf"));
		String all = page("all");
		assertTrue(all.contains("../CB/MATH-1/2024/SUMMER_REP_PART-A_VFRENCH-VGERMAN/"));
		assertTrue(all.contains("a,b&amp;c.pdf"));
		assertTrue(all.indexOf("second.pdf") < all.indexOf("files.zip"));
		assertTrue(all.contains("data-i18n=\"oral\""));
		assertTrue(all.contains("data-i18n=\"date\">Date</th>"));
		assertTrue(all.contains("data-i18n=\"statement\" class=\"document-link\">Statement</a>"));
	}

	@Test
	void generatesExamPagesWhenExerciseIndexIsAbsent() throws IOException {
		Files.delete(exams.resolve("exercises.csv"));
		FillExamsMain.generate(pages, data, Scope.FULL);
		assertTrue(page("CA/MATH/2024/SUMMER_NORMAL_VNONE").contains("/data/exams/source.pdf"));
		assertTrue(page("CD/MATH/2025/SUMMER_NORMAL_VNONE").contains("/data/exams/oral.pdf"));
		assertTrue(page("all").contains("../CD/MATH/2025/SUMMER_NORMAL_VNONE/"));
		assertTrue(page("CD/MATH").contains("2025/SUMMER_NORMAL_VNONE/"));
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
	void showsOnlyMatchingLanguageAlternativesAndCrossSectionReuse() throws IOException {
		Files.writeString(root.resolve("exam.template.html"), """
				{{TITLE}} {{LINKS}}
				{{#REUSE}}Shared: {{REUSE}}{{/REUSE}}
				{{#ALTERNATIVES}}Alternatives: {{ALTERNATIVES}}{{/ALTERNATIVES}}
				{{EXERCISES}}
				""");
		Files.writeString(exams.resolve("db.csv"), """
				Section,Subject,Year,Season,Subtype,Name,Language,Qualifier,Attachement,Source
				CA,MATH,2024,SUMMER,NORMAL,A,VFRENCH,STATEMENT,exams/fr.pdf,
				CA,MATH,2024,SUMMER,NORMAL,A,VGERMAN,STATEMENT,exams/de.pdf,
				CA,MATH,2024,SUMMER,NORMAL,A,VGERMAN,SOLUTION,exams/answer.pdf,
				CA,MATH,2024,SUMMER,NORMAL,A,VNONE,STATEMENT,exams/unknown.pdf,
				CA,MATH,2024,SUMMER,NORMAL,B,VENGLISH,STATEMENT,exams/b.pdf,CA:MATH:2024:SUMMER:NORMAL:A_VGERMAN:STATEMENT
				CA,MATH,2024,SUMMER,REP,A,VENGLISH,STATEMENT,exams/rep.pdf,
				CB,MATH,2024,SUMMER,NORMAL,A,VFRENCH,STATEMENT,exams/cb.pdf,CA:MATH:2024:SUMMER:NORMAL:A_VFRENCH:STATEMENT
				""");
		Files.writeString(exams.resolve("exercises.csv"), """
				Section,Subject,Year,Season,Subtype,Name,Qualifier,Source,Exercise Index,Alternative Index,Attachment,SourceExam
				CA,MATH,2024,SUMMER,NORMAL,A_VFRENCH,STATEMENT,exams/fr.pdf,1,,exams/a.webp,
				CA,MATH,2024,SUMMER,REP,A_VENGLISH,STATEMENT,exams/rep.pdf,1,,exams/rep.webp,
				""");
		FillExamsMain.generate(pages, data, Scope.FULL);
		String french = page("CA/MATH/2024/SUMMER_NORMAL_A_VFRENCH");
		assertTrue(french.contains("Shared:"));
		assertTrue(french.indexOf("Alternatives:") > french.indexOf("Shared:"));
		String alternatives = french.substring(french.indexOf("Alternatives:"));
		assertEquals(1, alternatives.split("href=", -1).length - 1);
		assertTrue(alternatives.contains("href=\"../SUMMER_NORMAL_A_VGERMAN/\""));
		String german = page("CA/MATH/2024/SUMMER_NORMAL_A_VGERMAN");
		assertTrue(german.contains("exams/de.pdf"));
		assertTrue(german.contains("href=\"../SUMMER_NORMAL_A_VFRENCH/\""));
		assertFalse(german.contains("Shared:"));
		String retry = page("CA/MATH/2024/SUMMER_REP_A_VENGLISH");
		assertFalse(retry.contains("Shared:"));
		assertFalse(retry.contains("Alternatives:"));
		assertFalse(retry.contains("{{"));
		assertFalse(page("CB/MATH/2024/SUMMER_NORMAL_A_VFRENCH").contains("Alternatives:"));
	}

	@Test
	void groupsImagesAndShowsTheWholeReuseGroup() throws IOException {
		FillExamsMain.generate(pages, data, Scope.EXAM);
		String html = page("CB/MATH-1/2024/SUMMER_REP_PART-A_VFRENCH-VGERMAN");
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
