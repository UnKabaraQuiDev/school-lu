package lu.kbra.school_lu.common;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.io.input.BOMInputStream;

public final class IndexCsv {
	private static final CSVFormat INPUT = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get();

	private IndexCsv() {
	}

	public static CSVParser read(final Path file) throws IOException {
		final var input = BOMInputStream.builder().setPath(file).get();
		try {
			return CSVParser.builder().setInputStream(input).setFormat(IndexCsv.INPUT).get();
		} catch (IOException | RuntimeException ex) {
			try {
				input.close();
			} catch (final IOException closeError) {
				ex.addSuppressed(closeError);
			}
			throw ex;
		}
	}

	public static void
			write(Path file, final List<String> headers, final List<? extends List<?>> rows, final String lineEnding, final boolean bom)
					throws IOException {
		if (Files.isSymbolicLink(file)) {
			file = file.toRealPath();
		}
		final Path temporary = Files.createTempFile(file.getParent(), ".index-", ".tmp");
		try {
			final var format = CSVFormat.DEFAULT.builder().setRecordSeparator(lineEnding).get();
			try (var writer = Files.newBufferedWriter(temporary); var csv = new CSVPrinter(writer, format)) {
				if (bom) {
					writer.write('\uFEFF');
				}
				csv.printRecord(headers);
				csv.printRecords(rows);
			}
			FileUpdates.replace(temporary, file);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}
}
