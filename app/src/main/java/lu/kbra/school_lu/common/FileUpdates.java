package lu.kbra.school_lu.common;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class FileUpdates {
	private FileUpdates() {
	}

	public static void replace(final Path from, final Path to) throws IOException {
		try {
			Files.move(from, to, ATOMIC_MOVE, REPLACE_EXISTING);
		} catch (final AtomicMoveNotSupportedException ex) {
			Files.move(from, to, REPLACE_EXISTING);
		}
	}
}
