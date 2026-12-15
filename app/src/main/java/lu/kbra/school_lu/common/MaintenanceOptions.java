package lu.kbra.school_lu.common;

import java.nio.file.Path;

public record MaintenanceOptions(Path exams, boolean apply) {
	public static boolean help(final String[] args) {
		return java.util.Arrays.stream(args).anyMatch(arg -> "--help".equals(arg) || "-h".equals(arg));
	}

	public static MaintenanceOptions parse(final String[] args, final boolean allowApply) {
		Path exams = null;
		boolean apply = false;
		for (int i = 0; i < args.length; i++) {
			final String option = args[i];
			if ("--apply".equals(option) && allowApply) {
				apply = true;
			} else if ("--exams-dir".equals(option) && i + 1 < args.length) {
				exams = Path.of(args[++i]);
			} else {
				throw new IllegalArgumentException("Invalid or incomplete option: " + option);
			}
		}
		return new MaintenanceOptions(ExamFiles.examsDirectory(exams).toAbsolutePath().normalize(), apply);
	}
}
