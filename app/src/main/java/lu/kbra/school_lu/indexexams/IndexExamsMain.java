package lu.kbra.school_lu.indexexams;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import lu.kbra.school_lu.common.ExamName;
import lu.kbra.school_lu.common.IndexCsv;
import lu.kbra.school_lu.common.MaintenanceOptions;
import lu.kbra.school_lu.common.Repository;

public final class IndexExamsMain {
	private static final List<String> HEADER = List
			.of("Section", "Subject", "Year", "Season", "Subtype", "Name", "Qualifier", "Attachement", "Source");

	private record Attachment(ExamName exam, String path, String source) {
		List<String> row() {
			List<String> fields = new ArrayList<>(exam.fields());
			fields.add(path);
			fields.add(source);
			return fields;
		}
	}

	private IndexExamsMain() {
	}

	public static void main(String[] args) throws IOException {
		if (MaintenanceOptions.help(args)) {
			System.out.println("Usage: IndexExamsMain [--repo-root PATH]");
			return;
		}
		var repo = Repository.fromArgs(args);
		List<Attachment> attachments = new ArrayList<>();
		for (Path path : repo.examEntries(name -> name.endsWith(".pdf") || name.endsWith(".zip"))) {
			ExamName exam = ExamName.attachment(path);
			if (exam == null) {
				System.err.println("[SKIP] Unrecognized exam filename: " + repo.relative(path));
				continue;
			}
			attachments.add(new Attachment(exam, repo.relative(path), ExamName.sourceKey(path)));
		}
		attachments.sort(Comparator.comparing((Attachment entry) -> entry.exam().session(), ExamName.Session.ORDER)
				.thenComparing(entry -> entry.exam().name())
				.thenComparing(entry -> entry.exam().qualifier())
				.thenComparing(Attachment::path)
				.thenComparing(Attachment::source));
		Path output = repo.exams().resolve("db.csv");
		IndexCsv.write(output, HEADER, attachments.stream().map(Attachment::row).toList(), "\r\n", false);
		System.out.printf("Wrote %d attachments to %s%n", attachments.size(), output);
	}
}
