package lu.kbra.school_lu.indexexams;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import lu.kbra.school_lu.common.ExamDates;
import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.IndexCsv;
import lu.kbra.school_lu.common.MaintenanceOptions;
import lu.kbra.school_lu.common.Repository;

public final class IndexExamsMain {
	private static final List<String> HEADER = List.of("Section",
			"Subject",
			"Year",
			"Season",
			"Subtype",
			"Name",
			"Language",
			"Qualifier",
			"Attachement",
			"Source",
			"Date",
			"SHA256");

	private record Attachment(ExamName exam, String path, String source, String date, String sha256) {
		List<String> row() {
			final var session = this.exam.session();
			return List.of(session.section(),
					session.subject(),
					session.year(),
					session.season(),
					session.subtype(),
					session.name(),
					session.language(),
					this.exam.qualifier(),
					this.path,
					this.source,
					this.date,
					this.sha256);
		}
	}

	private IndexExamsMain() {
	}

	static String sha256(final Path path) throws IOException {
		try {
			final MessageDigest digest = MessageDigest.getInstance("SHA-256");
			try (var input = Files.newInputStream(path)) {
				final byte[] buffer = new byte[65536];
				int count;
				while ((count = input.read(buffer)) != -1)
					digest.update(buffer, 0, count);
			}
			return HexFormat.of().formatHex(digest.digest());
		} catch (NoSuchAlgorithmException impossible) {
			throw new IllegalStateException(impossible);
		}
	}

	public static void main(final String[] args) throws IOException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: IndexExamsMain [--repo-root PATH]");
			return;
		}
		final var repo = Repository.fromArgs(args);
		final List<Attachment> attachments = new ArrayList<>();
		final Map<Path, String> hashes = new HashMap<>();
		final ExamDates dates = ExamDates.read(repo.exams());
		for (final Path path : repo.examEntries(name -> name.endsWith(".pdf") || name.endsWith(".zip"))) {
			final ExamName exam = ExamName.attachment(path);
			if (exam == null) {
				System.err.println("[SKIP] Unrecognized exam filename: " + repo.relative(path));
				continue;
			}
			final Path real = path.toRealPath();
			String hash = hashes.get(real);
			if (hash == null) {
				hash = sha256(real);
				hashes.put(real, hash);
			}
			attachments.add(new Attachment(exam, repo.relative(path), ExamName.sourceKey(path), dates.date(path), hash));
		}
		// Identity is content, not the current symlink target. Elect one deterministic source per hash.
		final Map<String, Attachment> sources = new HashMap<>();
		for (final Attachment entry : attachments) {
			sources.merge(entry.sha256(), entry, (a, b) -> a.path().compareTo(b.path()) <= 0 ? a : b);
		}
		attachments.replaceAll(entry -> {
			final Attachment source = sources.get(entry.sha256());
			final var session = source.exam().session();
			final String reference = String.join(":",
					session.section(),
					session.subject(),
					session.year(),
					session.season(),
					session.subtype(),
					session.part(),
					source.exam().qualifier());
			return new Attachment(entry
					.exam(), entry.path(), entry.path().equals(source.path()) ? "" : reference, entry.date(), entry.sha256());
		});
		attachments.sort(Comparator.comparing((final Attachment entry) -> entry.exam().session(), ExamName.Session.ORDER)
				.thenComparing(entry -> entry.exam().qualifier())
				.thenComparing(Attachment::path)
				.thenComparing(Attachment::source));
		final Path output = repo.exams().resolve("db.csv");
		IndexCsv.write(output, IndexExamsMain.HEADER, attachments.stream().map(Attachment::row).toList(), "\r\n", false);
		System.out.printf("Wrote %d attachments to %s%n", attachments.size(), output);
	}
}
