package lu.kbra.school_lu.crop;

import java.nio.file.Path;

import lu.kbra.school_lu.common.ExamFiles;

public record CropOptions(Path exams, int workers, String matcher) {
	public static CropOptions parse(final String[] args, final boolean headless) {
		Path exams = null;
		int workers = 1;
		String matcher = "*";
		for (int i = 0; i < args.length; i++) {
			final String option = args[i];
			if (headless && "--headless".equals(option)) {
				continue;
			}
			if (!"--exams-dir".equals(option) && !(headless && ("--workers".equals(option) || "--matcher".equals(option)))) {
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
