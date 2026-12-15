package lu.kbra.school_lu.crop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import lu.kbra.school_lu.common.FileUpdates;

public final class TagStore {
	private final Path file;

	public TagStore(final Path exams) {
		this.file = exams.resolve(".tags-cache");
	}

	public List<String> read() throws IOException {
		return this.lines()
				.stream()
				.map(TagStore::tag)
				.filter(value -> !value.isEmpty())
				.distinct()
				.sorted(String.CASE_INSENSITIVE_ORDER)
				.toList();
	}

	public void update(final Collection<String> additions, final String removal) throws IOException {
		final var lines = new ArrayList<>(this.lines());
		boolean changed = removal != null && lines.removeIf(line -> TagStore.tag(line).equals(removal));
		final List<String> existing = lines.stream().map(TagStore::tag).toList();
		for (final String value : additions.stream().sorted(Comparator.naturalOrder()).toList()) {
			if (!existing.contains(value)) {
				lines.add(value + "=");
				changed = true;
			}
		}
		if (!changed) {
			return;
		}
		final Path temp = Files.createTempFile(this.file.getParent(), ".crop-tags-", ".tmp");
		try {
			Files.write(temp, lines);
			FileUpdates.replace(temp, this.file);
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	private List<String> lines() throws IOException {
		return Files.exists(this.file) ? Files.readAllLines(this.file) : List.of();
	}

	private static String tag(final String line) {
		final int equals = line.indexOf('=');
		return equals < 0 || line.stripLeading().startsWith("#") ? "" : line.substring(0, equals).strip();
	}
}
