package lu.kbra.school_lu.common;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;

public record Repository(Path root) {
	public static Repository fromArgs(final String[] args) {
		if (args.length == 2 && "--repo-root".equals(args[0])) {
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
		return this.root.resolve("exams");
	}

	public String relative(final Path path) {
		return this.root.relativize(path).toString().replace(File.separatorChar, '/');
	}

	public List<Path> examEntries(final Predicate<String> matches) throws IOException {
		try (var paths = Files.walk(this.exams())) {
			// Keep link paths, including dangling PDFs, without traversing directory links.
			return paths.filter(path -> !path.equals(this.exams()))
					.filter(path -> matches.test(path.getFileName().toString()))
					.sorted()
					.toList();
		}
	}
}
