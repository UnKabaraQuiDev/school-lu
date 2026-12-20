package lu.kbra.school_lu.indexexams;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import lu.kbra.school_lu.common.ExamDates;
import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.IndexCsv;
import lu.kbra.school_lu.common.MaintenanceOptions;
import lu.kbra.school_lu.common.Repository;

public final class IndexExamsMain {
	private static final List<String> HEADER = List
			.of("Section", "Subject", "Year", "Season", "Subtype", "Name", "Language", "Qualifier", "Attachement", "Source", "Date");

	private record Attachment(ExamName exam, String path, String source, String date) {
		List<String> row() {
			final var session = exam.session();
			return List.of(session.section(),
					session.subject(),
					session.year(),
					session.season(),
					session.subtype(),
					session.name(),
					session.language(),
					exam.qualifier(),
					path,
					source,
					date);
		}
	}

	private IndexExamsMain() {
	}

	public static void main(final String[] args) throws IOException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: IndexExamsMain [--repo-root PATH]");
			return;
		}
		final var repo = Repository.fromArgs(args);
		final List<Attachment> attachments = new ArrayList<>();
		final ExamDates dates = ExamDates.read(repo.exams());
		for (final Path path : repo.examEntries(name -> name.endsWith(".pdf") || name.endsWith(".zip"))) {
			final ExamName exam = ExamName.attachment(path);
			if (exam == null) {
				System.err.println("[SKIP] Unrecognized exam filename: " + repo.relative(path));
				continue;
			}
			attachments.add(new Attachment(exam, repo.relative(path), ExamName.sourceKey(path), dates.date(path)));
		}
		attachments.sort(Comparator.comparing((final Attachment entry) -> entry.exam().session(), ExamName.Session.ORDER)
				.thenComparing(entry -> entry.exam().qualifier())
				.thenComparing(Attachment::path)
				.thenComparing(Attachment::source));
		final Path output = repo.exams().resolve("db.csv");
		IndexCsv.write(output, IndexExamsMain.HEADER, attachments.stream().map(Attachment::row).toList(), "\r\n", false);
		System.out.printf("Wrote %d attachments to %s%n", attachments.size(), output);
	}
}
