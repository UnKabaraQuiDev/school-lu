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
				CA,MATH,2024,JANUARY,NORMAL,,VNONE,STATEMENT,exams/leap.pdf,,2024-02-29
				CA,MATH,2021,JANUARY,NORMAL,,VNONE,STATEMENT,exams/first.pdf,,2021-02-01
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
	void ignoresUnrelatedSeasonsAndKeepsAjouUnderItsSeason() throws IOException {
		Files.writeString(exams.resolve("db.csv"), """
				CA,MATH,2024,SUMMER,AJOU,VFRENCH,STATEMENT,exams/ajou.pdf,
				CA,OTHER,2000,EXERCICES,NORMAL,VNONE,STATEMENT,exams/ignore.pdf,
				CA,OTHER,2001,AJOU,NORMAL,VNONE,STATEMENT,exams/ignore.pdf,
				""", java.nio.file.StandardOpenOption.APPEND);
		FillExamsMain.generate(pages, data, Scope.COVERAGE);
		String ca = page("CA/all");
		assertFalse(ca.contains("2000"));
		assertFalse(ca.contains("2001"));
		assertFalse(ca.contains("OTHER"));
		assertTrue(ca.contains("id=\"year-2024\" colspan=\"5\""));
		assertTrue(ca.contains("colspan=\"3\">SUMMER</th><th scope=\"colgroup\" colspan=\"2\">SEPTEMBER</th>"));
		assertTrue(ca.contains("scope=\"col\">AJOU</th><th scope=\"col\">NORMAL</th>"));
		assertTrue(ca.contains("href=\"/data/exams/ajou.pdf\""));
		assertEquals(1, ca.split("<td></td>", -1).length - 1);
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
		String missing = "<td data-i18n-aria-label=\"missing\" aria-label=\"Missing\">✗</td>";
		for (String dir : new String[] { "coverage", "CA/all" }) {
			String html = page(dir);
			assertTrue(html.contains("rowspan=\"4\"><a"));
			assertTrue(html.contains(">DATA</th>" + missing + missing + "<td></td>" + missing + missing));
			assertTrue(html.contains(">SOLUTION</th><td></td><td></td>" + missing + "<td></td><td></td>"));
			assertTrue(html.contains(">ORAL</th><td></td><td class=\"found\">"));
			assertTrue(html.contains("href=\"/data/exams/oral.pdf\""));
			assertTrue(html.contains("href=\"/data/exams/ajou.pdf\""));
			assertEquals(6, html.split("aria-label=\"Missing\"", -1).length - 1);
		}
	}

	@Test
	void generatesMergedCoverageWithOverridesAndScopedAjouColumns() throws IOException {
		// This test uses legacy, unnamed document requirements.
		Path db = exams.resolve("db.csv");
		Files.writeString(db, Files.readString(db).replace("PART-A_VFRENCH-VGERMAN", "VFRENCH-VGERMAN"));
		Files.writeString(root.resolve("requirements.properties"), """
				# This subject also requires supporting files.
				CB_MATH-1=DATA, STATEMENT, SOLUTION
				CB_OTHER=ORAL,STATEMENT
				""");
		Files.writeString(exams.resolve("db.csv"), """
				CB,MATH-1,2024,SEPTEMBER,AJOU,VGERMAN,SOLUTION,exams/key.pdf,
				CB,MATH-1,2024,SUMMER,NORMAL,VFRENCH,STATEMENT,exams/a&b.pdf,
				""", java.nio.file.StandardOpenOption.APPEND);
		FillExamsMain.generate(pages, data, Scope.COVERAGE);
		String all = page("coverage");
		assertTrue(all.contains(">STATEMENT</th>"));
		assertFalse(all.contains(">ENONCE</th>"));
		assertFalse(all.contains("<a href="));
		assertTrue(all.contains("id=\"year-2024\" colspan=\"7\""));
		assertTrue(all.contains("colspan=\"2\">JANUARY</th>"));
		assertTrue(all.contains("colspan=\"2\">SUMMER</th>"));
		assertTrue(all.contains("colspan=\"3\">SEPTEMBER</th>"));
		assertTrue(all.contains("id=\"year-2025\" colspan=\"4\""));
		assertEquals(1, all.split(">AJOU</th>", -1).length - 1);
		String cb = page("CB/all");
		assertTrue(cb.contains(">STATEMENT</th>"));
		assertFalse(cb.contains(">ENONCE</th>"));
		assertTrue(cb.contains("rowspan=\"5\"><a target=\"_blank\" rel=\"noopener\" href=\"/exam-db/CB/all/\">CB</a>"));
		assertTrue(cb.contains("rowspan=\"3\"><a target=\"_blank\" rel=\"noopener\" href=\"/exam-db/CB/MATH-1/\">MATH-1</a>"));
		assertTrue(cb.contains("rowspan=\"2\">OTHER</th>"));
		assertTrue(cb.contains(">ORAL</th>"));
		assertTrue(cb.contains("href=\"/data/exams/a&amp;b.pdf\""));
		assertTrue(cb.contains("target=\"_blank\" rel=\"noopener\" href=\"/exam-db/CB/MATH-1/2024/\""));
		assertTrue(cb.contains(
				">DATA</th><td data-i18n-aria-label=\"missing\" aria-label=\"Missing\">✗</td><td class=\"found\"><a target=\"_blank\" rel=\"noopener\" href=\"/data/exams/files.zip\""));
		assertEquals(4, cb.split("<td></td>", -1).length - 1);
		assertEquals(4, cb.split("class=\"found\"", -1).length - 1);
		assertFalse(cb.contains("/CA/MATH/"));
		String ca = page("CA/all");
		assertFalse(ca.contains("AJOU"));
		assertFalse(ca.contains(">DATA</th>"));
		assertTrue(ca.contains(">SOLUTION</th>"));
		assertEquals(1, ca.split("class=\"found\"", -1).length - 1);
		assertFalse(ca.contains("JANUARY"));
		assertEquals(7, ca.split("aria-label=\"Missing\"", -1).length - 1);
	}

	@Test
	void rejectsUnknownFileTypesInRequirements() throws IOException {
		Files.writeString(root.resolve("requirements.properties"), "CI_FRANC=STATEMENT,TYPO");
		assertThrows(IllegalArgumentException.class, () -> FillExamsMain.generate(pages, data, Scope.COVERAGE));
		assertFalse(Files.exists(root.resolve("coverage/index.html")));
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
		assertTrue(all.contains("data-i18n=\"date\">Date</th>"));
		assertTrue(all.contains("data-i18n=\"statement\" class=\"document-link\">Statement</a>"));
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
