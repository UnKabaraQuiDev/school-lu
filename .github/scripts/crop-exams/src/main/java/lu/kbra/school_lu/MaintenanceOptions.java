package lu.kbra.school_lu;

import java.nio.file.Path;

record MaintenanceOptions(Path exams, boolean apply) {
    static boolean help(String[] args) {
        return java.util.Arrays.stream(args).anyMatch(arg -> arg.equals("--help") || arg.equals("-h"));
    }

    static MaintenanceOptions parse(String[] args, boolean allowApply) {
        Path exams = null;
        boolean apply = false;
        for (int i = 0; i < args.length; i++) {
            String option = args[i];
            if (option.equals("--apply") && allowApply) {
                apply = true;
            } else if (option.equals("--exams-dir") && i + 1 < args.length) {
                exams = Path.of(args[++i]);
            } else {
                throw new IllegalArgumentException("Invalid or incomplete option: " + option);
            }
        }
        return new MaintenanceOptions(ExamFiles.examsDirectory(exams).toAbsolutePath().normalize(), apply);
    }
}
