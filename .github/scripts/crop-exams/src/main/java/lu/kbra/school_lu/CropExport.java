package lu.kbra.school_lu;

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

import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.IIOImage;

import org.apache.pdfbox.rendering.ImageType;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

public final class CropExport {
    private CropExport() {}

    public static void save(Path pdf, List<Box> boxes, boolean images, boolean index) throws IOException {
        Path output = ExamFiles.ensureDirectory(ExamFiles.output(pdf));
        Path staging = Files.createTempDirectory(output, ".crop-");
        boolean keepBackup = false;
        try {
            Set<String> replacements = new LinkedHashSet<>();
            if (images) {
                exportImages(pdf, boxes, staging);
                boxes.forEach(box -> replacements.add(imageName(box.index())));
            }
            if (index) {
                ExamFiles.writeIndex(staging.resolve("index.csv"), boxes);
                replacements.add("index.csv");
            }

            Set<String> affected = new LinkedHashSet<>(replacements);
            if (images) {
                try (var files = Files.list(output)) {
                    files.filter(path -> Files.isRegularFile(path, NOFOLLOW_LINKS))
                            .map(path -> path.getFileName().toString())
                            .filter(name -> name.matches("(?i)[0-9]+\\.webp"))
                            .forEach(affected::add);
                }
            }
            Path backup = Files.createDirectory(staging.resolve("previous"));
            for (String name : affected) {
                Path target = output.resolve(name);
                if (Files.exists(target, NOFOLLOW_LINKS)) {
                    if (!Files.isRegularFile(target, NOFOLLOW_LINKS)) {
                        throw new IOException("Expected an output file at " + target);
                    }
                    Files.copy(target, backup.resolve(name));
                }
            }

            List<String> committed = new ArrayList<>();
            try {
                for (String name : affected) {
                    Path target = output.resolve(name);
                    if (replacements.contains(name)) {
                        replace(staging.resolve(name), target);
                    } else {
                        Files.deleteIfExists(target);
                    }
                    committed.add(name);
                }
            } catch (IOException failure) {
                for (int i = committed.size() - 1; i >= 0; i--) {
                    String name = committed.get(i);
                    try {
                        Path previous = backup.resolve(name);
                        if (Files.exists(previous)) {
                            replace(previous, output.resolve(name));
                        } else {
                            Files.deleteIfExists(output.resolve(name));
                        }
                    } catch (IOException rollback) {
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
                removeStaging(staging);
            }
        }
    }

    static void replace(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, ATOMIC_MOVE, REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
            Files.move(from, to, REPLACE_EXISTING);
        }
    }

    public static String imageName(int index) { return index + ".webp"; }

    private static void exportImages(Path pdf, List<Box> boxes, Path staging) throws IOException {
        if (boxes.isEmpty()) {
            return;
        }
        try (var pages = new PdfPages(pdf)) {
            float scale = pages.outputScale();
            Map<Integer, BufferedImage> rendered = new LinkedHashMap<>(4, .75f, true);
            for (Box box : boxes) {
                var image = CropImage.render(box, pages.layout(), scale, page -> {
                    var existing = rendered.get(page);
                    if (existing != null) {
                        return existing;
                    }
                    var fresh = pages.render(page, scale, ImageType.ARGB);
                    rendered.put(page, fresh);
                    if (rendered.size() > 2) {
                        rendered.remove(rendered.keySet().iterator().next());
                    }
                    return fresh;
                });
                writeWebp(staging.resolve(imageName(box.index())), image);
            }
        }
    }

    private static void writeWebp(Path file, BufferedImage image) throws IOException {
        var writers = ImageIO.getImageWritersByFormatName("webp");
        if (!writers.hasNext()) {
            throw new IOException("WebP writer is unavailable");
        }
        var writer = writers.next();
        try (var stream = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(stream);
            var params = writer.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            params.setCompressionType("Lossy");
            params.setCompressionQuality(.95f);
            writer.write(null, new IIOImage(image, null, null), params);
        } finally {
            writer.dispose();
        }
    }

    private static void removeStaging(Path directory) {
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ex) {
            System.err.println("Could not remove temporary files in " + directory + ": " + ex.getMessage());
        }
    }
}
