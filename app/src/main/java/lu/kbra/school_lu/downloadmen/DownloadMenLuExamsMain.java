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

	public static void main(String[] args) throws IOException, InterruptedException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: DownloadMenLuExamsMain [--repo-root PATH]");
			return;
		}
		run(Repository.fromArgs(args), PortalSession.PORTAL);
	}

	static void run(Repository repo, URI endpoint) throws IOException, InterruptedException {
		Path men = repo.root().resolve("men.lu");
		try (var csv = IndexCsv.read(men.resolve("index.csv"))) {
			var missing = REQUIRED_COLUMNS.stream().filter(column -> !csv.getHeaderNames().contains(column)).toList();
			if (!missing.isEmpty()) {
				throw new IOException("CSV is missing required columns: " + String.join(", ", missing));
			}
			Path root = men.resolve("downloads");
			ensureDirectory(root);
			try (var portal = new PortalSession(endpoint, repo.root().resolve(".local/cookies.txt"))) {
				for (CSVRecord row : csv) {
					String id = field(row, "Id");
					String title = field(row, "CombinedTitle");
					String filename = title.substring(title.lastIndexOf('/') + 1);
					if (id.isEmpty() || !filename.contains(".")) {
						continue;
					}
					try {
						Path output = destination(root, title);
						if (Files.exists(output, NOFOLLOW_LINKS)) {
							System.out.println("Already exists: " + output);
							continue;
						}
						download(portal, id, output);
					} catch (IOException | InvalidPathException ex) {
						System.err.printf("Failed to download %s (id=%s): %s%n", title, id, ex.getMessage());
					}
				}
			}
		}
	}

	private static String field(CSVRecord row, String name) {
		return row.isSet(name) ? row.get(name).strip() : "";
	}

	private static Path destination(Path root, String title) throws IOException {
		Path output = root;
		for (Path part : Path.of(title)) {
			String name = part.toString();
			if (name.equals(".") || name.equals("..") || name.matches("[A-Za-z]:")) {
				continue;
			}
			output = output.resolve(part);
		}
		if (output.equals(root) || !output.startsWith(root)) {
			throw new IOException("Invalid download path: " + title);
		}
		Path parent = root;
		for (Path part : root.relativize(output.getParent())) {
			if (!part.toString().isEmpty()) {
				parent = parent.resolve(part);
				ensureDirectory(parent);
			}
		}
		return output;
	}

	private static void ensureDirectory(Path path) throws IOException {
		try {
			Files.createDirectory(path);
		} catch (FileAlreadyExistsException ex) {
			if (!Files.isDirectory(path, NOFOLLOW_LINKS)) {
				throw ex;
			}
		}
	}

	private static void download(PortalSession portal, String id, Path output) throws IOException, InterruptedException {
		Path temporary = Files.createTempFile(output.getParent(), ".download-", ".tmp");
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
