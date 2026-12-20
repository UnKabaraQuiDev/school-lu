package lu.kbra.school_lu.extractpdf;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.MaintenanceOptions;

public final class ExtractPdfFromZipsMain {
	private static final List<String> SUFFIXES = List.of("STATEMENT.pdf", "ENONCE.pdf", "CORRIGE.pdf", "ORAL.pdf");

	private ExtractPdfFromZipsMain() {
	}

	public static void main(final String[] args) {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: ExtractPdfFromZipsMain [--exams-dir PATH]");
			return;
		}
		try {
			if (ExtractPdfFromZipsMain.run(MaintenanceOptions.parse(args, false).exams()) != 0) {
				System.exit(1);
			}
		} catch (IOException | java.io.UncheckedIOException | IllegalArgumentException ex) {
			System.err.println("[ERROR] " + ex.getMessage());
			System.exit(1);
		}
	}

	static int run(final Path exams) throws IOException {
		if (!Files.isDirectory(exams)) {
			throw new IOException("Exams directory does not exist: " + exams);
		}
		final Path root = exams.toRealPath();
		List<Path> zips;
		try (var paths = Files.walk(root)) {
			zips = paths.filter(path -> path.getFileName().toString().endsWith(".zip")).filter(Files::isRegularFile).sorted().toList();
		}
		System.out.printf("Found %d ZIP files.%n", zips.size());
		int extracted = 0;
		int warnings = 0;
		for (final Path zip : zips) {
			System.out.println("[ZIP] " + root.relativize(zip));
			try (var archive = new ZipFile(zip.toFile(), java.nio.charset.Charset.forName("IBM437"))) {
				final var entries = archive.entries();
				while (entries.hasMoreElements()) {
					final ZipEntry entry = entries.nextElement();
					final String member = entry.getName().replace('\\', '/');
					final String filename = member.substring(member.lastIndexOf('/') + 1);
					if (entry.isDirectory() || ExtractPdfFromZipsMain.SUFFIXES.stream().noneMatch(filename::endsWith)) {
						continue;
					}
					final Path basename = Path.of(ExamName.normalizedFilename(filename));
					if (basename.getRoot() != null || basename.getNameCount() != 1) {
						throw new ZipException("Invalid PDF filename: " + basename);
					}
					final Path destination = zip.getParent().resolve(basename);
					switch (ExtractPdfFromZipsMain.extract(archive, entry, destination)) {
					case EXTRACTED -> {
						System.out.println("  [EXTRACT] " + basename);
						extracted++;
					}
					case IDENTICAL -> System.out.println("  [OK] Already exists: " + basename);
					case DIFFERENT -> {
						System.out.println("  [WARNING] Existing file differs: " + destination);
						warnings++;
					}
					}
				}
			} catch (IOException | IllegalArgumentException ex) {
				System.err.println("  [ERROR] Failed to process " + zip + ": " + ex.getMessage());
				warnings++;
			}
		}
		System.out.printf("%nDone.%nZIP files:  %d%nExtracted:  %d%nWarnings:   %d%n", zips.size(), extracted, warnings);
		return warnings == 0 ? 0 : 1;
	}

	private enum Result {
		EXTRACTED,
		IDENTICAL,
		DIFFERENT
	}

	private static Result extract(final ZipFile archive, final ZipEntry entry, final Path destination) throws IOException {
		final Path staging = Files.createTempDirectory(destination.getParent(), ".exam-extract-");
		final Path temporary = staging.resolve("pdf");
		try {
			try (var source = new CheckedInputStream(archive.getInputStream(entry), new CRC32());
					var output = Files.newOutputStream(temporary)) {
				source.transferTo(output);
				if (source.getChecksum().getValue() != entry.getCrc()) {
					throw new ZipException("CRC mismatch for " + entry.getName());
				}
			}
			if (!Files.exists(destination, NOFOLLOW_LINKS)) {
				try {
					Files.copy(temporary, destination);
					return Result.EXTRACTED;
				} catch (final FileAlreadyExistsException ex) {
					// Another extraction published this filename while this entry was being read.
				}
			}
			return Files.isRegularFile(destination) && Files.mismatch(temporary, destination) == -1 ? Result.IDENTICAL : Result.DIFFERENT;
		} finally {
			Files.deleteIfExists(temporary);
			Files.delete(staging);
		}
	}
}
