package lu.kbra.school_lu.common;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;

public record Repository(Path root) {
	public static Repository fromArgs(String[] args) {
		if (args.length == 2 && args[0].equals("--repo-root")) {
			return new Repository(Path.of(args[1]).toAbsolutePath().normalize());
		}
		if (args.length != 0) {
			throw new IllegalArgumentException("Expected --repo-root PATH");
		}
		for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
			if (Files.exists(dir.resolve(".git"))) {
				return new Repository(dir);
			}
		}
		throw new IllegalArgumentException("Could not locate the repository. Use --repo-root PATH.");
	}

	public Path exams() {
		return root.resolve("exams");
	}

	public String relative(Path path) {
		return root.relativize(path).toString().replace(File.separatorChar, '/');
	}

	public List<Path> examEntries(Predicate<String> matches) throws IOException {
		try (var paths = Files.walk(exams())) {
			// Keep link paths, including dangling PDFs, without traversing directory links.
			return paths.filter(path -> !path.equals(exams()))
					.filter(path -> matches.test(path.getFileName().toString()))
					.sorted()
					.toList();
		}
	}
}
