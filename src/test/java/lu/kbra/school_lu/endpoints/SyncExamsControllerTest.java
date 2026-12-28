package lu.kbra.school_lu.endpoints;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;

import org.apache.commons.csv.CSVFormat;
import org.junit.jupiter.api.Test;

class SyncExamsControllerTest {
	private static String part(String csv) throws IOException {
		try (var parser = CSVFormat.DEFAULT.builder().setHeader().get().parse(new java.io.StringReader(csv))) {
			return SyncExamsController.partName(parser.iterator().next());
		}
	}

	@Test
	void acceptsCombinedAndSplitPartNames() throws IOException {
		assertEquals("PART-A_VFRENCH", part("Name\nPART-A_VFRENCH"));
		assertEquals("PART-A_VFRENCH", part("Name,Language\nPART-A,VFRENCH"));
		assertEquals("VFRENCH-VGERMAN", part("Name,Language\n,VFRENCH-VGERMAN"));
		assertThrows(IllegalArgumentException.class, () -> part("Name,Language\n,NONE"));
	}

	@Test
	void resolvesDifferentlyNamedAliasesToTheirRealDocument() throws IOException {
		final String csv = """
				Section,Subject,Year,Season,Subtype,Name,Language,Qualifier,Attachement,Source
				CB,PHYSI,2019,SEPTEMBER,AJOU,,VFRENCH,STATEMENT,original.pdf,
				CB,PHYSI,2019,SEPTEMBER,REP,AJOU,VFRENCH,STATEMENT,alias.pdf,CB:PHYSI:2019:SEPTEMBER:AJOU:VFRENCH:STATEMENT
				CC,PHYSI,2019,SEPTEMBER,REP,AJOU,VFRENCH,STATEMENT,second-alias.pdf,CB:PHYSI:2019:SEPTEMBER:REP:AJOU_VFRENCH:STATEMENT
				""";
		try (var parser = CSVFormat.DEFAULT.builder().setHeader().get().parse(new StringReader(csv))) {
			final var records = new HashMap<String, org.apache.commons.csv.CSVRecord>();
			for (final var record : parser) {
				records.put(SyncExamsController.reference(record), record);
			}
			assertEquals("original.pdf", SyncExamsController.sourceLocation("CB:PHYSI:2019:SEPTEMBER:REP:AJOU_VFRENCH:STATEMENT", records));
			assertEquals("original.pdf", SyncExamsController.sourceLocation("CC:PHYSI:2019:SEPTEMBER:REP:AJOU_VFRENCH:STATEMENT", records));
		}
	}

	@Test
	void rejectsCyclicSourceReferences() throws IOException {
		final String csv = """
				Section,Subject,Year,Season,Subtype,Name,Language,Qualifier,Attachement,Source
				CB,PHYSI,2019,SEPTEMBER,REP,,VFRENCH,STATEMENT,alias.pdf,CB:PHYSI:2019:SEPTEMBER:REP:VFRENCH:STATEMENT
				""";
		try (var parser = CSVFormat.DEFAULT.builder().setHeader().get().parse(new StringReader(csv))) {
			final var record = parser.iterator().next();
			final String key = SyncExamsController.reference(record);
			assertThrows(IllegalArgumentException.class, () -> SyncExamsController.sourceLocation(key, java.util.Map.of(key, record)));
		}
	}
}
