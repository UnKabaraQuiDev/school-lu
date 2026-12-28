package lu.kbra.school_lu.categorizer;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import lu.kbra.school_lu.common.ExamDates;
import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.FileUpdates;

final class LanguageRenamer {
	private static final Pattern UNKNOWN = Pattern.compile("(?i)(?<=_)VNONE(?=_(?:STATEMENT|ENONCE|CORRIGE|ORAL|DATA)\\.pdf$|\\.pdf$)");
	private final Map<Path, Path> links = new HashMap<>();
	private ExamDates dates;

	List<Path> scan(final Path root, final ExamImport.Catalog catalog) throws IOException {
		return this.scan(root, catalog, false);
	}

	List<Path> scan(final Path root, final ExamImport.Catalog catalog, final boolean dates) throws IOException {
		final var pending = new ArrayList<Path>();
		this.links.clear();
		this.dates = ExamDates.read(root);
		catalog.loadDates(root, this.dates);
		// Do not descend into linked directories. A linked PDF itself can be renamed.
		try (var paths = Files.walk(root)) {
			for (final var it = paths.iterator(); it.hasNext();) {
				final Path path = it.next();
				if (Files.isSymbolicLink(path)) {
					this.links.put(path, Files.readSymbolicLink(path));
				}
				final String name = path.getFileName().toString();
				if (!name.toLowerCase(Locale.ROOT).endsWith(".pdf") || !Files.isRegularFile(path)) {
					continue;
				}
				final var fields = ExamImport.parse(name);
				if (fields != null) {
					catalog.add(fields);
					catalog.index(path);
				}
				if (dates ? fields != null : LanguageRenamer.isUnknown(path)) {
					pending.add(path);
				}
			}
		}
		pending.sort(Comparator.comparing(Path::toString, String.CASE_INSENSITIVE_ORDER));
		if (dates) {
			pending.sort(Comparator.comparing(path -> !this.dates.date(path).isEmpty()));
		}
		return pending;
	}

	static boolean isUnknown(final Path pdf) {
		return LanguageRenamer.UNKNOWN.matcher(pdf.getFileName().toString()).find();
	}

	static Path target(final Path pdf, final String language) {
		final String code = ExamImport.languageFilename(language);
		if ("VNONE".equals(code)) {
			throw new IllegalArgumentException("Choose a language other than VNONE.");
		}
		final var marker = LanguageRenamer.UNKNOWN.matcher(pdf.getFileName().toString());
		if (!marker.find()) {
			throw new IllegalArgumentException("The selected PDF has no VNONE language marker.");
		}
		return pdf.resolveSibling(ExamName.normalizedFilename(marker.replaceFirst(code)));
	}

	void rename(final Path pdf, final String language) throws IOException {
		this.move(pdf, LanguageRenamer.target(pdf, language));
	}

	String date(final Path file) {
		return this.dates.date(file);
	}

	void saveDate(final Path file, final String date) throws IOException {
		this.dates.set(file, date);
	}

	record DateChange(Path file, String date) {
	}

	// Freeze completed scans at click time. Scans that finish during a run belong to the next review.
	List<DateChange> readyDates(final List<Path> files, final SortedList cache, final Map<Path, String> drafts) {
		final var changes = new ArrayList<DateChange>();
		for (final Path file : files) {
			final var scan = cache.result(file);
			if (scan == null || !this.dates.date(file).isEmpty()) {
				continue;
			}
			final String date = drafts.getOrDefault(file, scan.date()).strip();
			if (date.isEmpty()) {
				continue;
			}
			try {
				ExamDates.validate(date);
				changes.add(new DateChange(file, date));
			} catch (final IllegalArgumentException ignored) {
				// Leave incomplete edits in the review list.
			}
		}
		return List.copyOf(changes);
	}

	void move(final Path pdf, final Path target) throws IOException {
		final Path crop = ExamFiles.output(pdf);
		final Path newCrop = ExamFiles.output(target);
		final boolean moveCrop = Files.exists(crop, NOFOLLOW_LINKS);
		for (final Path path : List.of(target, newCrop)) {
			if (Files.exists(path, NOFOLLOW_LINKS)) {
				throw new FileAlreadyExistsException("Already exists: " + path);
			}
		}
		if (moveCrop && !Files.isDirectory(crop) && !Files.isSymbolicLink(crop)) {
			throw new IOException("Expected a crop directory at " + crop);
		}
		final Map<Path, Path> replacements = new HashMap<>();
		for (final var link : this.links.entrySet()) {
			final Path parent = link.getKey().getParent();
			final Path old = parent.resolve(link.getValue()).normalize();
			final Path next = old.equals(pdf) ? target
					: moveCrop && old.equals(crop) ? newCrop
					: null;
			if (next != null) {
				replacements.put(link.getKey(), link.getValue().isAbsolute() ? next : parent.relativize(next));
			}
		}

		final var changed = new ArrayList<Path>();
		boolean cropMoved = false;
		Files.move(pdf, target);
		try {
			if (moveCrop) {
				Files.move(crop, newCrop);
				cropMoved = true;
			}
			for (final var link : replacements.entrySet()) {
				LanguageRenamer.replaceLink(link.getKey(), this.links.get(link.getKey()), link.getValue());
				changed.add(link.getKey());
			}
			this.dates.renamed(pdf, target);
		} catch (final IOException failure) {
			for (final Path link : changed) {
				try {
					LanguageRenamer.replaceLink(link, replacements.get(link), this.links.get(link));
				} catch (final IOException ex) {
					failure.addSuppressed(ex);
				}
			}
			if (cropMoved) {
				LanguageRenamer.rollback(newCrop, crop, failure);
			}
			LanguageRenamer.rollback(target, pdf, failure);
			throw failure;
		}
		this.links.putAll(replacements);
		if (this.links.containsKey(pdf)) {
			this.links.put(target, this.links.remove(pdf));
		}
		if (moveCrop && this.links.containsKey(crop)) {
			this.links.put(newCrop, this.links.remove(crop));
		}
	}

	private static void rollback(final Path from, final Path to, final IOException failure) {
		try {
			Files.move(from, to);
		} catch (final IOException ex) {
			failure.addSuppressed(ex);
		}
	}

	private static void replaceLink(final Path link, final Path expected, final Path target) throws IOException {
		if (!Files.readSymbolicLink(link).equals(expected)) {
			throw new IOException("Link changed since loading: " + link);
		}
		final Path staging = Files.createTempDirectory(link.getParent(), ".rename-");
		final Path temp = staging.resolve("link");
		try {
			Files.createSymbolicLink(temp, target);
			FileUpdates.replace(temp, link);
		} finally {
			Files.deleteIfExists(temp);
			Files.deleteIfExists(staging);
		}
	}
}
