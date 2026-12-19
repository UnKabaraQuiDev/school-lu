package lu.kbra.school_lu.endpoints;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;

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
}
