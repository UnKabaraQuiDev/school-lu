package lu.kbra.school_lu;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;

public final class HeadlessMain {
    private HeadlessMain() {}

    public static void main(String[] args) {
        System.setProperty("java.awt.headless", "true");
        if (Arrays.asList(args).contains("--help")) {
            System.out.println("Usage: java -jar school-lu.jar [--exams-dir PATH] [--matcher GLOB] [--workers N]");
            return;
        }
        try {
            if (!run(CropOptions.parse(args, true))) {
                System.exit(1);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            System.exit(1);
        } catch (IOException | IllegalArgumentException ex) {
            System.err.println(ex.getMessage());
            System.exit(1);
        }
    }

    private static boolean run(CropOptions options) throws IOException, InterruptedException {
        PathMatcher matcher = options.exams().getFileSystem().getPathMatcher("glob:" + options.matcher());
        boolean absolute = options.matcher().startsWith(options.exams().getRoot().toString());
        Map<Path, List<Path>> jobs = new LinkedHashMap<>();
        for (Path pdf : ExamFiles.pdfs(options.exams())) {
            if (matches(matcher, pdf, absolute) && Files.isRegularFile(ExamFiles.index(pdf))) {
                Path output = ExamFiles.output(pdf).toRealPath();
                jobs.computeIfAbsent(output, key -> new ArrayList<>()).add(pdf);
            }
        }
        if (jobs.isEmpty()) {
            System.out.println("No indexed PDFs match " + options.matcher() + " under " + options.exams());
            return true;
        }

        var pool = Executors.newFixedThreadPool(Math.min(jobs.size(), options.workers()));
        var completed = new ExecutorCompletionService<Path>(pool);
        int failures = 0;
        try {
            for (List<Path> aliases : jobs.values()) {
                Path pdf = aliases.get(0);
                completed.submit(() -> {
                    System.out.println("Exporting " + pdf);
                    try {
                        for (Path alias : aliases.subList(1, aliases.size())) {
                            if (!Files.isSameFile(pdf, alias) && Files.mismatch(pdf, alias) != -1) {
                                throw new IOException("Different PDFs share one crop directory: " + pdf + " and " + alias);
                            }
                        }
                        CropExport.save(pdf, ExamFiles.readBoxes(pdf), true, false);
                    } catch (Exception ex) {
                        throw new IOException("Export failed for " + pdf, ex);
                    }
                    return pdf;
                });
            }
            for (int i = 0; i < jobs.size(); i++) {
                try {
                    System.out.println("Exported " + completed.take().get());
                } catch (ExecutionException ex) {
                    failures++;
                    ex.getCause().printStackTrace(System.err);
                }
            }
        } finally {
            pool.shutdownNow();
        }
        System.out.printf("Export complete. %d succeeded, %d failed.%n", jobs.size() - failures, failures);
        return failures == 0;
    }

    private static boolean matches(PathMatcher matcher, Path pdf, boolean absolute) {
        if (absolute) {
            return matcher.matches(pdf);
        }
        // Like pathlib's relative match, try trailing path components.
        for (int i = pdf.getNameCount() - 1; i >= 0; i--) {
            if (matcher.matches(pdf.subpath(i, pdf.getNameCount()))) {
                return true;
            }
        }
        return false;
    }
}
