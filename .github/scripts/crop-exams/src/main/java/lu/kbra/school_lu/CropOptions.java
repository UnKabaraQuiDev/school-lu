package lu.kbra.school_lu;

import java.nio.file.Path;

public record CropOptions(Path exams, int workers, String matcher) {
    public static CropOptions parse(String[] args, boolean headless) {
        Path exams = null;
        int workers = 1;
        String matcher = "*";
        for (int i = 0; i < args.length; i++) {
            String option = args[i];
            if (headless && option.equals("--headless")) {
                continue;
            }
            if (!option.equals("--exams-dir") && !(headless
                    && (option.equals("--workers") || option.equals("--matcher")))) {
                throw new IllegalArgumentException("Unknown option " + option);
            }
            if (++i == args.length) {
                throw new IllegalArgumentException("Missing value for " + option);
            }
            switch (option) {
                case "--exams-dir" -> exams = Path.of(args[i]);
                case "--workers" -> workers = Integer.parseInt(args[i]);
                case "--matcher" -> matcher = args[i];
                default -> throw new AssertionError(option);
            }
        }
        if (workers < 1) {
            throw new IllegalArgumentException("--workers must be at least 1");
        }
        return new CropOptions(ExamFiles.examsDirectory(exams), workers, matcher.isEmpty() ? "*" : matcher);
    }
}
