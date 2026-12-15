package lu.kbra.school_lu.indexmen;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

import lu.kbra.school_lu.common.IndexCsv;
import lu.kbra.school_lu.common.MaintenanceOptions;
import lu.kbra.school_lu.common.Repository;
import lu.kbra.school_lu.men.PortalSession;

public final class IndexMenLuExamsMain {
	private static final String ROOT_FOLDER = "1919";
	private static final List<String> HEADER = List.of("Id", "ParentId", "Title", "CombinedTitle");

	private final PortalSession portal;
	private final Set<String> visited = new HashSet<>();
	private final List<List<String>> rows = new ArrayList<>();

	private IndexMenLuExamsMain(final PortalSession portal) {
		this.portal = portal;
	}

	public static void main(final String[] args) throws IOException, InterruptedException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: IndexMenLuExamsMain [--repo-root PATH]");
			return;
		}
		IndexMenLuExamsMain.run(Repository.fromArgs(args), PortalSession.PORTAL);
	}

	static void run(final Repository repo, final URI endpoint) throws IOException, InterruptedException {
		try (var portal = new PortalSession(endpoint, repo.root().resolve(".local/cookies.txt"))) {
			final var index = new IndexMenLuExamsMain(portal);
			index.visit(IndexMenLuExamsMain.ROOT_FOLDER, "", "");
			final Path output = repo.root().resolve("men.lu/index.csv");
			Files.createDirectories(output.getParent());
			IndexCsv.write(output, IndexMenLuExamsMain.HEADER, index.rows, "\r\n", true);
			System.out.printf("Wrote %d entries to %s%n", index.rows.size(), output);
		}
	}

	private void visit(final String folderId, final String parentId, final String prefix) throws IOException, InterruptedException {
		if (!this.visited.add(folderId)) {
			return;
		}
		for (final JsonNode item : this.folderItems(folderId)) {
			final String id = item.path("itemId").asText("");
			final String title = item.path("itemName").asText("");
			if (title.isEmpty()) {
				System.err.println("Skipping unnamed item " + id + " in folder " + folderId);
				continue;
			}
			final String combined = prefix + title;
			this.rows.add(List.of(id, parentId, title, combined));
			if (item.path("isFolder").asBoolean()) {
				if (id.isEmpty()) {
					throw new IOException("Missing folder ID for " + combined);
				}
				this.visit(id, id, combined + "/");
			}
		}
	}

	private List<JsonNode> folderItems(final String folderId) throws IOException, InterruptedException {
		final var page = this.portal.page(folderId, 0);
		if (!page.path("folder").isObject() || page.path("folder").isEmpty()) {
			throw new IOException("Portal response has no folder object for " + folderId);
		}
		final int total = page.path("totalCount").asInt();
		final List<JsonNode> items = new ArrayList<>();
		page.path("items").forEach(items::add);
		while (items.size() < total) {
			final var more = this.portal.page(folderId, items.size()).path("items");
			if (more.isEmpty()) {
				System.err.printf("No more items for folder %s at offset %d%n", folderId, items.size());
				break;
			}
			more.forEach(items::add);
		}
		return items;
	}
}
