package lu.kbra.school_lu.crop;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;

import org.apache.pdfbox.rendering.ImageType;

import lu.kbra.school_lu.common.Box;
import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.FileUpdates;
import lu.kbra.school_lu.common.PdfPages;

public final class CropExport {
	private CropExport() {
	}

	public static void save(final Path pdf, final List<Box> boxes, final boolean images, final boolean index) throws IOException {
		final Path output = ExamFiles.ensureDirectory(ExamFiles.output(pdf));
		final Path staging = Files.createTempDirectory(output, ".crop-");
		boolean keepBackup = false;
		try {
			final Set<String> replacements = new LinkedHashSet<>();
			if (images) {
				CropExport.exportImages(pdf, boxes, staging);
				boxes.forEach(box -> replacements.add(CropExport.imageName(box.index())));
			}
			if (index) {
				ExamFiles.writeIndex(staging.resolve("index.csv"), boxes);
				replacements.add("index.csv");
			}

			final Set<String> affected = new LinkedHashSet<>(replacements);
			if (images) {
				try (var files = Files.list(output)) {
					files.filter(path -> Files.isRegularFile(path, NOFOLLOW_LINKS))
							.map(path -> path.getFileName().toString())
							.filter(name -> name.matches("(?i)[0-9]+\\.webp"))
							.forEach(affected::add);
				}
			}
			final Path backup = Files.createDirectory(staging.resolve("previous"));
			for (final String name : affected) {
				final Path target = output.resolve(name);
				if (Files.exists(target, NOFOLLOW_LINKS)) {
					if (!Files.isRegularFile(target, NOFOLLOW_LINKS)) {
						throw new IOException("Expected an output file at " + target);
					}
					Files.copy(target, backup.resolve(name));
				}
			}

			final List<String> committed = new ArrayList<>();
			try {
				for (final String name : affected) {
					final Path target = output.resolve(name);
					if (replacements.contains(name)) {
						FileUpdates.replace(staging.resolve(name), target);
					} else {
						Files.deleteIfExists(target);
					}
					committed.add(name);
				}
			} catch (final IOException failure) {
				for (int i = committed.size() - 1; i >= 0; i--) {
					final String name = committed.get(i);
					try {
						final Path previous = backup.resolve(name);
						if (Files.exists(previous)) {
							FileUpdates.replace(previous, output.resolve(name));
						} else {
							Files.deleteIfExists(output.resolve(name));
						}
					} catch (final IOException rollback) {
						failure.addSuppressed(rollback);
						keepBackup = true;
					}
				}
				if (keepBackup) {
					throw new IOException("Could not restore all output files. Backups are in " + backup, failure);
				}
				throw failure;
			}
		} finally {
			if (!keepBackup) {
				CropExport.removeStaging(staging);
			}
		}
	}

	public static String imageName(final int index) {
		return index + ".webp";
	}

	private static void exportImages(final Path pdf, final List<Box> boxes, final Path staging) throws IOException {
		if (boxes.isEmpty()) {
			return;
		}
		try (var pages = new PdfPages(pdf)) {
			final float scale = pages.outputScale();
			final Map<Integer, BufferedImage> rendered = new LinkedHashMap<>(4, .75f, true);
			for (final Box box : boxes) {
				final var image = CropImage.render(box, pages.layout(), scale, page -> {
					final var existing = rendered.get(page);
					if (existing != null) {
						return existing;
					}
					final var fresh = pages.render(page, scale, ImageType.ARGB);
					rendered.put(page, fresh);
					if (rendered.size() > 2) {
						rendered.remove(rendered.keySet().iterator().next());
					}
					return fresh;
				});
				CropExport.writeWebp(staging.resolve(CropExport.imageName(box.index())), image);
			}
		}
	}

	private static void writeWebp(final Path file, final BufferedImage image) throws IOException {
		final var writers = ImageIO.getImageWritersByFormatName("webp");
		if (!writers.hasNext()) {
			throw new IOException("WebP writer is unavailable");
		}
		final var writer = writers.next();
		try (var stream = ImageIO.createImageOutputStream(file.toFile())) {
			writer.setOutput(stream);
			final var params = writer.getDefaultWriteParam();
			params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			params.setCompressionType("Lossy");
			params.setCompressionQuality(.95f);
			writer.write(null, new IIOImage(image, null, null), params);
		} finally {
			writer.dispose();
		}
	}

	private static void removeStaging(final Path directory) {
		try (var paths = Files.walk(directory)) {
			for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		} catch (final IOException ex) {
			System.err.println("Could not remove temporary files in " + directory + ": " + ex.getMessage());
		}
	}
}
