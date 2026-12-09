package lu.kbra.school_lu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.FileSystemLoopException;
import java.nio.file.FileVisitResult;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static java.nio.file.FileVisitOption.FOLLOW_LINKS;
import static java.nio.file.FileVisitResult.CONTINUE;
import static java.nio.file.FileVisitResult.SKIP_SUBTREE;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

public final class ExamFiles {
    public static final List<String> HEADERS = List.of("Index", "Name", "PosX", "PosY", "Width", "Height", "Tags");
    private static final CSVFormat INDEX = CSVFormat.DEFAULT.builder().setHeader(HEADERS.toArray(String[]::new)).get();

    private ExamFiles() {}

    public static Path examsDirectory(Path explicit) {
        if (explicit != null) {
            return explicit.toAbsolutePath().normalize();
        }
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path exams = dir.resolve("exams");
            if (Files.isDirectory(exams)) {
                return exams;
            }
        }
        throw new IllegalArgumentException("Could not locate exams/. Use --exams-dir PATH.");
    }

    public static List<Path> pdfs(Path exams) throws IOException {
        List<Path> pdfs = new ArrayList<>();
        Files.walkFileTree(exams, EnumSet.of(FOLLOW_LINKS), Integer.MAX_VALUE, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attrs) {
                return !directory.equals(exams) && hidden(directory) ? SKIP_SUBTREE : CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile() && !hidden(file)
                        && file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                    pdfs.add(file);
                }
                return CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException error) throws IOException {
                if (error instanceof FileSystemLoopException || !file.equals(exams) && hidden(file)) {
                    return CONTINUE;
                }
                throw error;
            }
        });
        pdfs.sort(Comparator.comparing(path -> path.toString().toLowerCase(Locale.ROOT)));
        return List.copyOf(pdfs);
    }

    private static boolean hidden(Path path) {
        return path.getFileName().toString().startsWith(".");
    }

    /** Resolves directory links even when the final directory has yet to be created. */
    public static Path directoryLocation(Path path) throws IOException {
        return directoryLocation(path.toAbsolutePath().normalize(), new LinkedHashSet<>());
    }

    private static Path directoryLocation(Path path, Set<Path> resolving) throws IOException {
        if (!resolving.add(path)) {
            throw new FileSystemLoopException(path.toString());
        }
        try {
            return path.toRealPath();
        } catch (NoSuchFileException missing) {
            if (path.getParent() == null) {
                throw missing;
            }
            Path parent = directoryLocation(path.getParent(), resolving);
            if (Files.isSymbolicLink(path)) {
                return directoryLocation(parent.resolve(Files.readSymbolicLink(path)).normalize(), resolving);
            }
            return parent.resolve(path.getFileName());
        } finally {
            resolving.remove(path);
        }
    }

    public static Path ensureDirectory(Path path) throws IOException {
        return Files.createDirectories(directoryLocation(path));
    }

    public static Path output(Path pdf) {
        String name = pdf.getFileName().toString();
        return pdf.resolveSibling(name.substring(0, name.length() - 4));
    }

    public static Path index(Path pdf) { return output(pdf).resolve("index.csv"); }

    public static List<Box> readBoxes(Path pdf) throws IOException {
        Path index = index(pdf);
        if (Files.notExists(index)) {
            return List.of();
        }
        Map<Integer, Box> boxes = new TreeMap<>();
        Map<Integer, List<Rect>> subtractions = new TreeMap<>();
        var format = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get();
        try (var reader = Files.newBufferedReader(index); var csv = format.parse(reader)) {
            for (var row : csv) {
                try {
                    int number = Integer.parseInt(row.get("Index").strip());
                    Rect rect = new Rect(Double.parseDouble(row.get("PosX")), Double.parseDouble(row.get("PosY")),
                            Double.parseDouble(row.get("Width")), Double.parseDouble(row.get("Height")));
                    if (!Double.isFinite(rect.right()) || !Double.isFinite(rect.bottom())
                            || rect.width() <= 0 || rect.height() <= 0 || number == 0) {
                        continue;
                    }
                    if (number < 0) {
                        subtractions.computeIfAbsent(-number, key -> new ArrayList<>()).add(rect);
                    } else {
                        boxes.put(number, new Box(number, row.get("Name").strip(), rect,
                                tags(row.isSet("Tags") ? row.get("Tags") : ""), List.of()));
                    }
                } catch (IllegalArgumentException ex) {
                    System.err.println("Skipping invalid crop row " + row.getRecordNumber() + " in " + index);
                }
            }
        }
        return boxes.values().stream().map(box -> new Box(box.index(), box.name(), box.bounds(), box.tags(),
                subtractions.getOrDefault(box.index(), List.of()))).toList();
    }

    public static List<String> tags(String value) {
        return List.copyOf(new LinkedHashSet<>(Arrays.asList(value.strip().split("(?U)\\s+"))))
                .stream().filter(tag -> !tag.isEmpty()).toList();
    }

    static void writeIndex(Path file, List<Box> boxes) throws IOException {
        try (var writer = Files.newBufferedWriter(file); var csv = new CSVPrinter(writer, INDEX)) {
            for (Box box : boxes) {
                writeRow(csv, box.index(), box.name(), box.bounds(), String.join(" ", box.tags()));
                for (Rect rect : box.subtractions()) {
                    writeRow(csv, -box.index(), "", rect, "");
                }
            }
        }
    }

    private static void writeRow(CSVPrinter csv, int index, String name, Rect rect, String tags) throws IOException {
        csv.printRecord(index, name, number(rect.x()), number(rect.y()), number(rect.width()),
                number(rect.height()), tags);
    }

    public static String number(double value) {
        return java.math.BigDecimal.valueOf(value).setScale(4, java.math.RoundingMode.HALF_EVEN)
                .stripTrailingZeros().toPlainString();
    }
}
