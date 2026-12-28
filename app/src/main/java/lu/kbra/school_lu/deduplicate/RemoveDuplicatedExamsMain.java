package lu.kbra.school_lu.deduplicate;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import lu.kbra.school_lu.common.ExamFiles;
import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.FileUpdates;
import lu.kbra.school_lu.common.MaintenanceOptions;

public final class RemoveDuplicatedExamsMain {
	private static final Pattern LANGUAGE = Pattern
			.compile("_(" + ExamName.LANGUAGE_CODES + ")_(?:STATEMENT|ENONCE|CORRIGE|ORAL|DATA)\\.pdf$", Pattern.CASE_INSENSITIVE);

	private RemoveDuplicatedExamsMain() {
	}

	public static void main(final String[] args) {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: RemoveDuplicatedExamsMain [--exams-dir PATH] [--apply]");
			return;
		}
		try {
			final var options = MaintenanceOptions.parse(args, true);
			RemoveDuplicatedExamsMain.run(options.exams(), options.apply());
		} catch (IOException | java.io.UncheckedIOException | IllegalArgumentException ex) {
			System.err.println("[ERROR] " + ex.getMessage());
			System.exit(1);
		}
	}

	static void run(final Path directory, final boolean apply) throws IOException {
		final Path exams = directory.toRealPath();
		if (!Files.isDirectory(exams)) {
			throw new IOException("Expected an exams directory at " + exams);
		}
		final Comparator<Path> alphabetical = Comparator.comparing((final Path path) -> path.toString().toLowerCase(Locale.ROOT))
				.thenComparing(Path::toString);
		System.out.printf("[INFO] Scanning: %s%n[INFO] Mode: %s%n", exams, apply ? "APPLY" : "DRY-RUN");
		List<Path> pdfs;
		try (var paths = Files.walk(exams)) {
			pdfs = paths.filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pdf"))
					.filter(path -> Files.isRegularFile(path) || Files.isSymbolicLink(path))
					.sorted(alphabetical)
					.toList();
		}

		System.out.printf("[INFO] Found %d PDF files%n", pdfs.size());
		final Map<Path, Path> aliases = new HashMap<>();
		final List<Path> readable = new ArrayList<>();
		final Set<Path> plannedDirectories = new HashSet<>();
		for (final Path pdf : pdfs) {
			if (Files.isRegularFile(pdf)) {
				readable.add(pdf);
			} else {
				try {
					RemoveDuplicatedExamsMain.repairLink(exams, pdf, apply, plannedDirectories);
				} catch (final IOException ex) {
					System.err.println("[WARNING] Could not repair " + exams.relativize(pdf) + ": " + ex.getMessage());
				}
			}
		}
		final var groups = RemoveDuplicatedExamsMain.groupByHash(readable);
		int groupCount = 0;
		int duplicateCount = 0;
		for (final List<Path> copies : groups.values()) {
			if (copies.size() < 2) {
				continue;
			}
			copies.sort(Comparator.comparing(Files::isSymbolicLink).thenComparing(alphabetical));
			final Path preferred = copies.get(0);
			for (final Path duplicate : copies.subList(1, copies.size())) {
				aliases.put(duplicate, preferred);
			}
			groupCount++;
			duplicateCount += copies.size() - 1;
		}
		System.out.printf("[INFO] Found %d duplicate group(s), %d duplicate PDF(s)%n", groupCount, duplicateCount);
		for (final Path pdf : readable) {
			try {
				RemoveDuplicatedExamsMain.maintain(pdf, aliases.get(pdf), apply, plannedDirectories);
			} catch (final IOException ex) {
				System.err.println("[WARNING] Could not process " + exams.relativize(pdf) + ": " + ex);
			}
		}
		if (!apply) {
			System.out.println("[INFO] Dry run complete. Use --apply to make the changes.");
		} else {
			System.out.println("[INFO] Done");
		}
	}

	private static void repairLink(final Path exams, final Path child, final boolean apply, final Set<Path> plannedDirectories)
			throws IOException {
		final Path old = child.getParent().resolve(Files.readSymbolicLink(child)).normalize();
		final var source = RemoveDuplicatedExamsMain.LANGUAGE.matcher(old.getFileName().toString());
		final var alias = RemoveDuplicatedExamsMain.LANGUAGE.matcher(child.getFileName().toString());
		if (!source.find() || !alias.find() || !old.startsWith(exams) || !Files.notExists(old, NOFOLLOW_LINKS)) {
			throw new IOException("Cannot identify a renamed parent for " + old);
		}
		// Keep the parent's section, subject, session, optional name and qualifier intact.
		final String filename = old.getFileName().toString();
		final Path target = old.resolveSibling(filename.substring(0, source.start(1)) + alias.group(1) + filename.substring(source.end(1)));
		if (!Files.isRegularFile(target, NOFOLLOW_LINKS) || !target.toRealPath().startsWith(exams)) {
			throw new IOException("No matching parent PDF at " + target);
		}
		final Path crop = ExamFiles.output(child);
		final Path parentCrop = ExamFiles.output(target);
		if (Files.exists(crop, NOFOLLOW_LINKS) && !Files.isSymbolicLink(crop)) {
			throw new IOException("Refusing to replace existing crop data at " + crop);
		}
		RemoveDuplicatedExamsMain.ensureCrop(parentCrop, apply, plannedDirectories);
		RemoveDuplicatedExamsMain.change(child, target, apply);
		if (!RemoveDuplicatedExamsMain.linksTo(crop, parentCrop)) {
			RemoveDuplicatedExamsMain.change(crop, parentCrop, apply);
		}
	}

	private static void ensureCrop(final Path directory, final boolean apply, final Set<Path> plannedDirectories) throws IOException {
		if (!Files.isDirectory(directory) && (apply || plannedDirectories.add(directory))) {
			RemoveDuplicatedExamsMain.change(directory, null, apply);
		}
	}

	private static Map<String, List<Path>> groupByHash(final List<Path> pdfs) {
		final Map<String, List<Path>> groups = new LinkedHashMap<>();
		final Map<Path, String> hashes = new HashMap<>();
		int count = 0;
		int progress = 0;
		for (final Path pdf : pdfs) {
			try {
				final Path actual = pdf.toRealPath();
				String hash = hashes.get(actual);
				if (hash == null) {
					hash = RemoveDuplicatedExamsMain.sha256(actual);
					hashes.put(actual, hash);
				}
				groups.computeIfAbsent(hash, key -> new ArrayList<>()).add(pdf);
			} catch (final IOException ex) {
				System.err.println("[WARNING] Could not hash " + pdf + ": " + ex.getMessage());
			}
			final int percent = ++count * 100 / pdfs.size() / 10 * 10;
			if (percent > progress) {
				System.out.printf("[INFO] %d%% scanned%n", percent);
				progress = percent;
			}
		}
		return groups;
	}

	private static String sha256(final Path file) throws IOException {
		try {
			final var digest = MessageDigest.getInstance("SHA-256");
			try (var input = new DigestInputStream(Files.newInputStream(file), digest)) {
				input.transferTo(java.io.OutputStream.nullOutputStream());
			}
			return HexFormat.of().formatHex(digest.digest());
		} catch (final NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is unavailable", ex);
		}
	}

	private static void maintain(final Path pdf, final Path preferred, final boolean apply, final Set<Path> plannedDirectories)
			throws IOException {
		final Path target = (preferred == null ? pdf : preferred).toRealPath();
		final Path cropDirectory = ExamFiles.output(pdf);
		final Path targetDirectory = ExamFiles.output(target);
		RemoveDuplicatedExamsMain.ensureCrop(targetDirectory, apply, plannedDirectories);

		if (pdf.equals(target)) {
			return;
		}
		final boolean pdfLinked = RemoveDuplicatedExamsMain.linksTo(pdf, target);
		if (!pdfLinked && Files.mismatch(pdf, target) != -1) {
			throw new IOException("PDF changed since the duplicate scan: " + pdf);
		}
		final boolean directoryNeedsLink = !cropDirectory.equals(targetDirectory)
				&& !RemoveDuplicatedExamsMain.linksTo(cropDirectory, targetDirectory);
		if (directoryNeedsLink && Files.isDirectory(cropDirectory, NOFOLLOW_LINKS)
				&& ExamFiles.directoryLocation(targetDirectory).startsWith(cropDirectory.toRealPath())) {
			throw new IOException("Canonical crop directory is inside " + cropDirectory);
		}
		if (!pdfLinked) {
			RemoveDuplicatedExamsMain.change(pdf, target, apply);
		}
		if (directoryNeedsLink) {
			RemoveDuplicatedExamsMain.change(cropDirectory, targetDirectory, apply);
		}
	}

	private static boolean linksTo(final Path entry, final Path target) throws IOException {
		return Files.isSymbolicLink(entry) && ExamFiles.directoryLocation(entry).equals(ExamFiles.directoryLocation(target));
	}

	private static void change(final Path entry, final Path target, final boolean apply) throws IOException {
		final boolean exists = Files.exists(entry, NOFOLLOW_LINKS);
		final String action = (exists ? "Replace " : "Create ") + entry
				+ (target == null ? " with a directory" : " with a relative symlink to " + target);
		if (!apply) {
			System.out.println("[DRY-RUN] " + action);
			return;
		}

		final Path staging = Files.createTempDirectory(entry.getParent(), ".exam-deduplicate-");
		final Path replacement = staging.resolve("replacement");
		final Path previous = staging.resolve("previous");
		boolean keepBackup = false;
		try {
			if (target == null) {
				Files.createDirectory(replacement);
			} else {
				Files.createSymbolicLink(replacement, entry.getParent().toRealPath().relativize(target));
			}
			if (exists && (target == null || Files.isDirectory(entry, NOFOLLOW_LINKS))) {
				Files.move(entry, previous);
				try {
					Files.move(replacement, entry);
				} catch (final IOException ex) {
					try {
						Files.move(previous, entry);
					} catch (final IOException rollback) {
						keepBackup = true;
						ex.addSuppressed(rollback);
						throw new IOException("Could not restore " + entry + ". Backup: " + previous, ex);
					}
					throw ex;
				}
			} else if (exists) {
				FileUpdates.replace(replacement, entry);
			} else {
				Files.move(replacement, entry);
			}
			System.out.println("[INFO] " + action);
		} finally {
			if (!keepBackup) {
				RemoveDuplicatedExamsMain.removeTree(staging);
			}
		}
	}

	private static void removeTree(final Path root) throws IOException {
		try (var paths = Files.walk(root)) {
			for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(path);
			}
		}
	}
}
