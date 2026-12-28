package lu.kbra.school_lu.categorizer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.FileUpdates;

final class SortedList {
	private static final ObjectMapper JSON = new ObjectMapper();
	private final Path source;
	private final Path destination;
	private final Path cache;
	private final Map<Long, List<Path>> bySize = new HashMap<>();
	private Map<String, Map<String, List<String>>> destinations = new TreeMap<>();
	// Swing reads the checkmarks while the background worker updates and saves them.
	private final Map<Path, List<Path>> copied = new ConcurrentHashMap<>();

	private record Scan(long size, long modified, ExamOcr.Result result) {
	}

	private final Map<Path, Scan> scans = new ConcurrentHashMap<>();
	private final AtomicBoolean unsavedScans = new AtomicBoolean();
	private volatile String warning = "";
	private String comparisonWarning = "";
	private boolean writable = true;

	// Date review uses only the OCR cache and leaves copy records intact.
	SortedList(final Path source, final List<Path> pdfs) {
		this(source, null, pdfs, null);
	}

	SortedList(final Path source, final Path destination, final List<Path> pdfs, final ExamImport.Catalog catalog) {
		this.source = source;
		this.destination = destination;
		this.cache = source.resolve("sorted.list");
		try {
			for (final Path pdf : pdfs) {
				try {
					this.bySize.computeIfAbsent(Files.size(pdf), ignored -> new ArrayList<>()).add(pdf);
				} catch (final IOException ex) {
					this.comparisonWarning = "Could not read PDF size: " + ex.getMessage();
				}
			}
			if (Files.exists(this.cache)) {
				final ObjectNode data = SortedList.JSON.readValue(this.cache.toFile(), ObjectNode.class);
				final var results = data.remove("@ocr");
				this.destinations = SortedList.JSON.convertValue(data, new TypeReference<>() {
				});
				if (results != null) {
					for (final Path pdf : pdfs) {
						final var node = results.get(source.relativize(pdf).toString());
						if (node != null) {
							final Scan scan = SortedList.JSON.treeToValue(node, Scan.class);
							if (scan.size == Files.size(pdf) && scan.modified == Files.getLastModifiedTime(pdf).toMillis()) {
								this.scans.put(pdf, scan);
							}
						}
					}
				}
			}
			if (destination == null) {
				return;
			}
			final var saved = this.destinations.get(destination.toString());
			if (saved == null) {
				this.copied.putAll(catalog.existingCopies(destination, pdfs));
				this.save();
				return;
			}
			for (final Path pdf : pdfs) {
				final var names = saved.get(source.relativize(pdf).toString());
				if (names != null && !names.isEmpty()) {
					final var paths = new ArrayList<Path>();
					for (final String name : names) {
						final Path path = this.cachedPath(name);
						paths.add(SortedList.resolveRenamedCopy(pdf, path, catalog));
					}
					if (paths.stream().allMatch(Files::isRegularFile) && paths.stream().allMatch(target -> this.identical(pdf, target))) {
						this.copied.put(pdf, paths);
					}
				}
			}
			// Older caches and newly added duplicates can have just one checked copy.
			final int restored = this.copied.size();
			for (final var group : this.bySize.values()) {
				final var unchecked = group.stream().filter(pdf -> !this.contains(pdf)).toList();
				if (!unchecked.isEmpty()) {
					for (final Path pdf : group) {
						if (this.contains(pdf)) {
							this.checkDuplicates(pdf, unchecked);
						}
					}
				}
			}
			if (this.copied.size() != restored) {
				this.save();
			}
		} catch (final IOException | RuntimeException ex) {
			this.writable = false;
			this.warning = "Could not load sorted.list: " + ex.getMessage();
		}
	}

	private Path cachedPath(final String name) {
		final Path original = this.destination.resolve(name);
		if (Files.isRegularFile(original)) {
			return original;
		}
		final String filename = ExamName.normalizedFilename(original.getFileName().toString());
		final ExamName exam = ExamName.attachment(Path.of(filename));
		if (exam != null && Path.of(name).getNameCount() == 3) {
			final String section = exam.session().section();
			return this.destination.resolve(section).resolve(section + "_" + exam.session().subject()).resolve(filename);
		}
		return original.resolveSibling(filename);
	}

	// Rename mode can run without a source directory. Reconcile its changes when the source is
	// reopened.
	private static Path resolveRenamedCopy(final Path pdf, final Path old, final ExamImport.Catalog catalog) throws IOException {
		if (Files.exists(old) || !Files.isDirectory(old.getParent()) || ExamName.attachment(old) == null) {
			return old;
		}
		final var names = new java.util.HashSet<String>();
		names.add(ExamName.withDate(old.getFileName().toString(), ""));
		if (LanguageRenamer.isUnknown(old)) {
			for (final String language : catalog.languageCombinations()) {
				if (!"VNONE".equals(language)) {
					final Path target = LanguageRenamer.target(old, language);
					names.add(ExamName.withDate(target.getFileName().toString(), ""));
				}
			}
		}
		try (var children = Files.newDirectoryStream(old.getParent())) {
			for (final Path candidate : children) {
				if (!Files.isRegularFile(candidate) || ExamName.attachment(candidate) == null) {
					continue;
				}
				if (names.contains(ExamName.withDate(candidate.getFileName().toString(), "")) && Files.mismatch(pdf, candidate) == -1) {
					return candidate;
				}
			}
		}
		return old;
	}

	boolean contains(final Path pdf) {
		return this.copied.containsKey(pdf);
	}

	int size() {
		return this.copied.size();
	}

	String warning() {
		return this.warning.isEmpty() ? this.comparisonWarning : this.warning;
	}

	void record(final Path pdf, final List<Path> relativeTargets) {
		final var targets = relativeTargets.stream().map(this.destination::resolve).toList();
		// A forced replacement can invalidate a previously checked group.
		this.copied.entrySet()
				.removeIf(entry -> entry.getValue().stream().anyMatch(targets::contains) && !this.identical(pdf, entry.getKey()));
		this.copied.put(pdf, targets);
		try {
			this.checkDuplicates(pdf, this.bySize.getOrDefault(Files.size(pdf), List.of()));
		} catch (final IOException ex) {
			this.comparisonWarning = "Could not read PDF size: " + ex.getMessage();
		}
		this.save();
	}

	private void checkDuplicates(final Path pdf, final List<Path> candidates) {
		for (final Path candidate : candidates) {
			if (!this.contains(candidate) && this.identical(pdf, candidate)) {
				this.copied.put(candidate, this.copied.get(pdf));
			}
		}
	}

	private boolean identical(final Path first, final Path second) {
		try {
			return Files.mismatch(first, second) == -1;
		} catch (final IOException ex) {
			this.comparisonWarning = "Could not compare duplicate PDFs: " + ex.getMessage();
			return false;
		}
	}

	void deleted(final Path target) {
		if (this.copied.values().removeIf(paths -> paths.contains(target))) {
			this.save();
		}
	}

	ExamOcr.Result result(final Path pdf) {
		final Scan scan = this.scans.get(pdf);
		return scan == null ? null : scan.result;
	}

	void scanned(final Path pdf, final ExamOcr.Result result) throws IOException {
		this.scans.put(pdf, new Scan(Files.size(pdf), Files.getLastModifiedTime(pdf).toMillis(), result));
		// One writer can persist several concurrent completions in the same atomic replacement.
		this.unsavedScans.set(true);
		synchronized (this) {
			if (this.unsavedScans.getAndSet(false)) {
				this.save();
			}
		}
	}

	void renamed(final Path file, final Path target) {
		this.renamed(Map.of(file, target));
	}

	synchronized void renamed(final Map<Path, Path> changes) {
		boolean changed = false;
		for (final var entry : changes.entrySet()) {
			final var scan = this.scans.remove(entry.getKey());
			if (scan != null) {
				this.scans.put(entry.getValue(), scan);
				changed = true;
			}
		}
		if (changed) {
			this.save();
		}
	}

	private synchronized void save() {
		if (!this.writable) {
			return;
		}
		if (this.destination != null) {
			final Map<String, List<String>> entries = new TreeMap<>();
			this.copied.forEach((pdf, targets) -> entries.put(this.source.relativize(pdf).toString(),
					targets.stream().map(this.destination::relativize).map(Path::toString).toList()));
			this.destinations.put(this.destination.toString(), entries);
		}
		try {
			final Path temp = Files.createTempFile(this.source, ".sorted-", ".tmp");
			try {
				final Map<String, Object> data = new TreeMap<>(this.destinations);
				final Map<String, Scan> results = new HashMap<>();
				this.scans.forEach((pdf, scan) -> results.put(this.source.relativize(pdf).toString(), scan));
				data.put("@ocr", results);
				SortedList.JSON.writeValue(temp.toFile(), data);
				FileUpdates.replace(temp, this.cache);
				this.warning = "";
			} finally {
				Files.deleteIfExists(temp);
			}
		} catch (final IOException ex) {
			this.warning = "Could not save sorted.list: " + ex.getMessage();
		}
	}
}
