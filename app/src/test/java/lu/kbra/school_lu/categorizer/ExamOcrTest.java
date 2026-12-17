package lu.kbra.school_lu.categorizer;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Rectangle;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExamOcrTest {
	private static ExamOcr.Result read(final String season, final String... tokens) {
		final var rows = new ArrayList<String>();
		for (int i = 0; i < tokens.length; i++) {
			rows.add("5\t1\t1\t1\t1\t1\t" + (10 + i * 70) + "\t10\t60\t20\t96\t" + tokens[i]);
		}
		final var page = new Rectangle(1000, 1000);
		return ExamOcr.parse(rows, 0, page, page, season);
	}

	@Test
	void matchesSeasonAndCollectsUniqueBaseCodes() {
		final var result = read("SUMMER", "31.02.24", "1/9/2023", "07.", "06.", "24", "GCC", "/", "GCF/GMM/GCC-ABC", "CX-4LANG", "GXXX");
		assertEquals("2024-06-07", result.date());
		assertEquals("SUMMER", result.season());
		assertEquals("GCC,GCF,GMM,CX,GXXX", result.sections());
		assertEquals(new Rectangle(140, 2, 220, 36), result.dateBox().pixels(new Rectangle(1000, 1000)));
		assertTrue(result.sectionBox().x() > result.dateBox().x());
		assertEquals("GCC,GCG,GSO", read("", "Section(s):", "Gcc", "/", "GcG/Gso", "ce", "Geld").sections());
		assertEquals("", read("", "31.02.24", "14:00", "GXXXX", "ABC", "CXX").date());
	}

	@Test
	void mapsMonthsAndPreservesOtherFieldsOnRerun() {
		for (final String date : List.of("23 mai 2019", "1er juin 2019", "2.7.19")) {
			assertEquals("SUMMER", read("", date).season());
		}
		assertEquals("JANUARY", read("", "1-1-2024").season());
		assertEquals("JANUARY", read("", "29 février 2024").season());
		final var result = read("", "3/9/24", "CA");
		assertEquals("SEPTEMBER", result.season());
		final var changed = result.replace(ExamOcr.Field.SECTIONS, read("", "GCC", "1.1.23"));
		assertEquals("GCC", changed.sections());
		assertEquals(result.date(), changed.date());
		assertSame(changed, changed.replace(ExamOcr.Field.DATE, ExamOcr.Result.EMPTY));
		final Path file = Path.of("MATH_juin_repêchage.pdf");
		final var values = changed.apply(ExamImport.suggest(file, new ExamImport.Catalog(), null), OcrBatch.season(file));
		assertEquals("2024", values.year());
		assertEquals("2024-09-03", values.date());
		assertEquals("SUMMER", values.season());
		assertEquals("REP", values.subtype());
	}

	@Test
	void persistsScansAndSortsWithinSession(@TempDir final Path source) throws IOException {
		final var catalog = new ExamImport.Catalog();
		final Path rep = Files.writeString(source.resolve("a_REP.pdf"), "a");
		final Path first = Files.writeString(source.resolve("z.pdf"), "b");
		final Path second = Files.writeString(source.resolve("b.pdf"), "c");
		final Path other = Files.writeString(source.resolve("other.pdf"), "d");
		final Path unknown = Files.writeString(source.resolve("unknown.pdf"), "e");
		final var files = new ArrayList<>(List.of(unknown, rep, other, second, first));
		final var cache = new SortedList(source, source.resolve("out"), files, catalog);
		cache.scanned(rep, read("", "01.05.24"));
		cache.scanned(first, read("", "22.05.24", "CA"));
		cache.scanned(second, read("", "02.06.24"));
		cache.scanned(other, read("", "01.09.24"));
		cache.scanned(unknown, ExamOcr.Result.EMPTY);
		final var reopened = new SortedList(source, source.resolve("elsewhere"), files, catalog);
		assertEquals(cache.result(first), reopened.result(first));
		assertEquals(ExamOcr.Result.EMPTY, reopened.result(unknown));
		assertFalse(reopened.contains(first));
		OcrBatch.sort(files, reopened);
		assertEquals(List.of(first, second, rep, other, unknown), files);
		Files.writeString(first, "changed");
		assertNull(new SortedList(source, source.resolve("out"), files, catalog).result(first));
	}
}
