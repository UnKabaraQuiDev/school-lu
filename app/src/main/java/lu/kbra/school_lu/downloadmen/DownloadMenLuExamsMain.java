package lu.kbra.school_lu.downloadmen;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.net.URI;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;

import org.apache.commons.csv.CSVRecord;

import lu.kbra.school_lu.common.IndexCsv;
import lu.kbra.school_lu.common.MaintenanceOptions;
import lu.kbra.school_lu.common.Repository;
import lu.kbra.school_lu.men.PortalSession;

public final class DownloadMenLuExamsMain {
	private static final List<String> REQUIRED_COLUMNS = List.of("Id", "Title", "CombinedTitle");

	private DownloadMenLuExamsMain() {
	}

	public static void main(final String[] args) throws IOException, InterruptedException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: DownloadMenLuExamsMain [--repo-root PATH]");
			return;
		}
		DownloadMenLuExamsMain.run(Repository.fromArgs(args), PortalSession.PORTAL);
	}

	static void run(final Repository repo, final URI endpoint) throws IOException, InterruptedException {
		final Path men = repo.root().resolve("men.lu");
		try (var csv = IndexCsv.read(men.resolve("index.csv"))) {
			final var missing = DownloadMenLuExamsMain.REQUIRED_COLUMNS.stream()
					.filter(column -> !csv.getHeaderNames().contains(column))
					.toList();
			if (!missing.isEmpty()) {
				throw new IOException("CSV is missing required columns: " + String.join(", ", missing));
			}
			final Path root = men.resolve("downloads");
			DownloadMenLuExamsMain.ensureDirectory(root);
			try (var portal = new PortalSession(endpoint, repo.root().resolve(".local/cookies.txt"))) {
				for (final CSVRecord row : csv) {
					final String id = DownloadMenLuExamsMain.field(row, "Id");
					final String title = DownloadMenLuExamsMain.field(row, "CombinedTitle");
					final String filename = title.substring(title.lastIndexOf('/') + 1);
					if (id.isEmpty() || !filename.contains(".")) {
						continue;
					}
					try {
						final Path output = DownloadMenLuExamsMain.destination(root, title);
						if (Files.exists(output, NOFOLLOW_LINKS)) {
							System.out.println("Already exists: " + output);
							continue;
						}
						DownloadMenLuExamsMain.download(portal, id, output);
					} catch (IOException | InvalidPathException ex) {
						System.err.printf("Failed to download %s (id=%s): %s%n", title, id, ex.getMessage());
					}
				}
			}
		}
	}

	private static String field(final CSVRecord row, final String name) {
		return row.isSet(name) ? row.get(name).strip() : "";
	}

	private static Path destination(final Path root, final String title) throws IOException {
		Path output = root;
		for (final Path part : Path.of(title)) {
			final String name = part.toString();
			if (".".equals(name) || "..".equals(name) || name.matches("[A-Za-z]:")) {
				continue;
			}
			output = output.resolve(part);
		}
		if (output.equals(root) || !output.startsWith(root)) {
			throw new IOException("Invalid download path: " + title);
		}
		Path parent = root;
		for (final Path part : root.relativize(output.getParent())) {
			if (!part.toString().isEmpty()) {
				parent = parent.resolve(part);
				DownloadMenLuExamsMain.ensureDirectory(parent);
			}
		}
		return output;
	}

	private static void ensureDirectory(final Path path) throws IOException {
		try {
			Files.createDirectory(path);
		} catch (final FileAlreadyExistsException ex) {
			if (!Files.isDirectory(path, NOFOLLOW_LINKS)) {
				throw ex;
			}
		}
	}

	private static void download(final PortalSession portal, final String id, final Path output) throws IOException, InterruptedException {
		final Path temporary = Files.createTempFile(output.getParent(), ".download-", ".tmp");
		try {
			System.out.printf("Downloading %s (id=%s)%n", output, id);
			portal.download(id, temporary);
			Files.move(temporary, output);
			System.out.println("Saved: " + output);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}
}
