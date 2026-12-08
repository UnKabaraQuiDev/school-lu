package lu.kbra.school_lu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

public final class RemoveDuplicatedExamsMain {
    private RemoveDuplicatedExamsMain() {}

    public static void main(String[] args) {
        if (MaintenanceOptions.help(args)) {
            System.out.println("Usage: RemoveDuplicatedExamsMain [--exams-dir PATH] [--apply]");
            return;
        }
        try {
            var options = MaintenanceOptions.parse(args, true);
            run(options.exams(), options.apply());
        } catch (IOException | java.io.UncheckedIOException | IllegalArgumentException ex) {
            System.err.println("[ERROR] " + ex.getMessage());
            System.exit(1);
        }
    }

    static void run(Path directory, boolean apply) throws IOException {
        Path exams = directory.toRealPath();
        if (!Files.isDirectory(exams)) {
            throw new IOException("Expected an exams directory at " + exams);
        }
        Comparator<Path> alphabetical = Comparator.comparing((Path path) -> path.toString().toLowerCase(Locale.ROOT))
                .thenComparing(Path::toString);
        System.out.printf("[INFO] Scanning: %s%n[INFO] Mode: %s%n", exams, apply ? "APPLY" : "DRY-RUN");
        List<Path> pdfs;
        try (var paths = Files.walk(exams)) {
            pdfs = paths.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pdf"))
                    .sorted(alphabetical).toList();
        }

        System.out.printf("[INFO] Found %d PDF files%n", pdfs.size());
        Map<Path, Path> aliases = new HashMap<>();
        var groups = groupByHash(pdfs);
        int groupCount = 0;
        int duplicateCount = 0;
        for (List<Path> copies : groups.values()) {
            if (copies.size() < 2) {
                continue;
            }
            copies.sort(Comparator.comparing(Files::isSymbolicLink).thenComparing(alphabetical));
            Path preferred = copies.get(0);
            for (Path duplicate : copies.subList(1, copies.size())) {
                aliases.put(duplicate, preferred);
            }
            groupCount++;
            duplicateCount += copies.size() - 1;
        }
        System.out.printf("[INFO] Found %d duplicate group(s), %d duplicate PDF(s)%n", groupCount, duplicateCount);
        Set<Path> plannedDirectories = new HashSet<>();
        for (Path pdf : pdfs) {
            try {
                maintain(pdf, aliases.get(pdf), apply, plannedDirectories);
            } catch (IOException ex) {
                System.err.println("[WARNING] Could not process " + exams.relativize(pdf) + ": " + ex);
            }
        }
        if (!apply) {
            System.out.println("[INFO] Dry run complete. Use --apply to make the changes.");
        } else {
            System.out.println("[INFO] Done");
        }
    }

    private static Map<String, List<Path>> groupByHash(List<Path> pdfs) {
        Map<String, List<Path>> groups = new LinkedHashMap<>();
        Map<Path, String> hashes = new HashMap<>();
        int count = 0;
        int progress = 0;
        for (Path pdf : pdfs) {
            try {
                Path actual = pdf.toRealPath();
                String hash = hashes.get(actual);
                if (hash == null) {
                    hash = sha256(actual);
                    hashes.put(actual, hash);
                }
                groups.computeIfAbsent(hash, key -> new ArrayList<>()).add(pdf);
            } catch (IOException ex) {
                System.err.println("[WARNING] Could not hash " + pdf + ": " + ex.getMessage());
            }
            int percent = (++count * 100 / pdfs.size()) / 10 * 10;
            if (percent > progress) {
                System.out.printf("[INFO] %d%% scanned%n", percent);
                progress = percent;
            }
        }
        return groups;
    }

    private static String sha256(Path file) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var input = new DigestInputStream(Files.newInputStream(file), digest)) {
                input.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private static void maintain(Path pdf, Path preferred, boolean apply, Set<Path> plannedDirectories) throws IOException {
        Path target = (preferred == null ? pdf : preferred).toRealPath();
        Path cropDirectory = ExamFiles.output(pdf);
        Path targetDirectory = ExamFiles.output(target);
        if (!Files.isDirectory(targetDirectory) && (apply || plannedDirectories.add(targetDirectory))) {
            change(targetDirectory, null, apply);
        }

        if (pdf.equals(target)) {
            return;
        }
        boolean pdfLinked = linksTo(pdf, target);
        if (!pdfLinked && Files.mismatch(pdf, target) != -1) {
            throw new IOException("PDF changed since the duplicate scan: " + pdf);
        }
        boolean directoryNeedsLink = !cropDirectory.equals(targetDirectory) && !linksTo(cropDirectory, targetDirectory);
        if (directoryNeedsLink && Files.isDirectory(cropDirectory, NOFOLLOW_LINKS)
                && ExamFiles.directoryLocation(targetDirectory).startsWith(cropDirectory.toRealPath())) {
            throw new IOException("Canonical crop directory is inside " + cropDirectory);
        }
        if (!pdfLinked) {
            change(pdf, target, apply);
        }
        if (directoryNeedsLink) {
            change(cropDirectory, targetDirectory, apply);
        }
    }

    private static boolean linksTo(Path entry, Path target) throws IOException {
        return Files.isSymbolicLink(entry)
                && ExamFiles.directoryLocation(entry).equals(ExamFiles.directoryLocation(target));
    }

    private static void change(Path entry, Path target, boolean apply) throws IOException {
        boolean exists = Files.exists(entry, NOFOLLOW_LINKS);
        String action = (exists ? "Replace " : "Create ") + entry
                + (target == null ? " with a directory" : " with a relative symlink to " + target);
        if (!apply) {
            System.out.println("[DRY-RUN] " + action);
            return;
        }

        Path staging = Files.createTempDirectory(entry.getParent(), ".exam-deduplicate-");
        Path replacement = staging.resolve("replacement");
        Path previous = staging.resolve("previous");
        boolean keepBackup = false;
        try {
            if (target == null) {
                Files.createDirectory(replacement);
            } else {
                Files.createSymbolicLink(replacement, entry.getParent().toRealPath().relativize(target));
            }
            if (exists && (target == null || Files.isDirectory(entry, NOFOLLOW_LINKS))) {
                Files.move(entry, previous);
                try {
                    Files.move(replacement, entry);
                } catch (IOException ex) {
                    try {
                        Files.move(previous, entry);
                    } catch (IOException rollback) {
                        keepBackup = true;
                        ex.addSuppressed(rollback);
                        throw new IOException("Could not restore " + entry + ". Backup: " + previous, ex);
                    }
                    throw ex;
                }
            } else if (exists) {
                CropExport.replace(replacement, entry);
            } else {
                Files.move(replacement, entry);
            }
            System.out.println("[INFO] " + action);
        } finally {
            if (!keepBackup) {
                removeTree(staging);
            }
        }
    }

    private static void removeTree(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
