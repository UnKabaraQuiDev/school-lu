package lu.kbra.school_lu.endpoints;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import lu.kbra.pclib.PCUtils;
import lu.kbra.pclib.db.exception.NoMatchingRowException;
import lu.kbra.pclib.db.impl.DeferredDBTransaction;
import lu.kbra.pclib.db.transaction.DefaultTransactionOption;
import lu.kbra.school_lu.data.CurrentUser;
import lu.kbra.school_lu.data.ExamAttachmentType;
import lu.kbra.school_lu.data.ExamSeason;
import lu.kbra.school_lu.data.ExamType;
import lu.kbra.school_lu.data.UserPermissionType;
import lu.kbra.school_lu.db.data.ExamAttachmentData;
import lu.kbra.school_lu.db.data.ExamData;
import lu.kbra.school_lu.db.data.ExamPartData;
import lu.kbra.school_lu.db.data.ExamPartExamData;
import lu.kbra.school_lu.db.data.SectionData;
import lu.kbra.school_lu.db.data.SubjectData;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.db.table.ExamAttachmentTable;
import lu.kbra.school_lu.db.table.ExamPartExamTable;
import lu.kbra.school_lu.db.table.ExamPartTable;
import lu.kbra.school_lu.db.table.ExamTable;
import lu.kbra.school_lu.db.table.SectionTable;
import lu.kbra.school_lu.db.table.SubjectTable;
import lu.kbra.school_lu.service.UserPermissionService;

import lombok.extern.slf4j.Slf4j;

@RestController
@Slf4j
public class SyncExamsController {

	// Exercise rows and source keys still identify each language-qualified part.
	static String partName(final CSVRecord record) {
		final String name = PCUtils.nullIfBlank(record.get("Name"));
		if (!record.isMapped("Language")) {
			return name;
		}
		final String language = record.get("Language").strip();
		if (!language.matches("V[A-Z]{2,}(?:-V[A-Z]{2,})*")) {
			throw new IllegalArgumentException("Invalid language at record " + record.getRecordNumber());
		}
		return name == null ? language : name + "_" + language;
	}

	private final SectionTable sectionTable;
	private final SubjectTable subjectTable;
	private final ExamTable examTable;
	private final ExamPartExamTable examPartExamTable;
	private final ExamPartTable examPartTable;
	private final ExamAttachmentTable examAttachmentTable;
	private final UserPermissionService userPermissionService;
	private final Executor executor;

	public SyncExamsController(
			final SectionTable sectionTable,
			final SubjectTable subjectTable,
			final ExamTable examTable,
			final ExamPartExamTable examPartExamTable,
			final ExamPartTable examPartTable,
			final ExamAttachmentTable examAttachmentTable,
			final UserPermissionService userPermissionService,
			@Qualifier("applicationTaskExecutor") final Executor executor) {
		this.sectionTable = sectionTable;
		this.subjectTable = subjectTable;
		this.examTable = examTable;
		this.examPartExamTable = examPartExamTable;
		this.examPartTable = examPartTable;
		this.examAttachmentTable = examAttachmentTable;
		this.userPermissionService = userPermissionService;
		this.executor = executor;
	}

	@PostMapping("/exam-db/exams/update-index")
	public SseEmitter updateIndex(
			@CurrentUser final UserData userData,
			@RequestParam final MultipartFile file,
			@RequestParam final boolean allowSectionCreation,
			@RequestParam final boolean allowSubjectCreation) {

		this.userPermissionService.requireAllPermissions(userData,
				UserPermissionType.MANAGE_EXAM,
				UserPermissionType.MANAGE_SECTION,
				UserPermissionType.MANAGE_SUBJECT);

		return this.importIndex(file, allowSectionCreation, allowSubjectCreation);
	}

	SseEmitter importIndex(final MultipartFile file, final boolean allowSectionCreation, final boolean allowSubjectCreation) {
		final SseEmitter emitter = new SseEmitter(0L);

		if (file.isEmpty()) {
			try {
				emitter.send(SseEmitter.event().name("error").data("File is empty"));
			} catch (final IOException ignored) {
			}
			emitter.complete();
			return emitter;
		}

		final String filename = file.getOriginalFilename();
		if (filename == null || !filename.endsWith(".csv")) {
			try {
				emitter.send(SseEmitter.event().name("error").data("Only CSV files are allowed"));
			} catch (final IOException ignored) {
			}
			emitter.complete();
			return emitter;
		}

		this.executor.execute(() -> {
			try (DeferredDBTransaction transaction = this.examTable.getDatabase()
					.createTransaction(c -> c.enable(DefaultTransactionOption.DEFER_FOREIGN_KEYS))) {
				final CSVParser parser = CSVParser.parse(file.getInputStream(),
						StandardCharsets.UTF_8,
						CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).get());

				final Set<String> requiredHeaders = Set
						.of("Section", "Subject", "Year", "Season", "Subtype", "Name", "Qualifier", "Attachement", "Source");

				final Set<String> headers = new HashSet<>(parser.getHeaderNames());

				headers.remove("Date");
				headers.remove("Language"); // Optional for indexes generated before the split.
				if (!headers.equals(requiredHeaders)) {
					final Set<String> missingHeaders = new HashSet<>(requiredHeaders);
					missingHeaders.removeAll(headers);

					final Set<String> unexpectedHeaders = new HashSet<>(headers);
					unexpectedHeaders.removeAll(requiredHeaders);

					emitter.send(SseEmitter.event()
							.name("error")
							.data("Invalid headers. Missing: " + missingHeaders + ", unexpected: " + unexpectedHeaders));

					emitter.complete();
					return;
				}

				final List<CSVRecord> records = parser.getRecords();
				// Resolve original language-qualified parts before processing their aliases.
				records.sort(java.util.Comparator.comparing(row -> !row.get("Source").isBlank()));

				final int rowCount = records.size();

				final Map<String, SectionData> sectionDatas = new HashMap<>();
				final Map<String, Map<String, SubjectData>> subjectDatas = new HashMap<>();

				final SectionTable sectionTable = transaction.use(this.sectionTable);
				final SubjectTable subjectTable = transaction.use(this.subjectTable);
				final ExamTable examTable = transaction.use(this.examTable);
				final ExamPartExamTable examPartExamTable = transaction.use(this.examPartExamTable);
				final ExamPartTable examPartTable = transaction.use(this.examPartTable);
				final ExamAttachmentTable examAttachmentTable = transaction.use(this.examAttachmentTable);

				int index = 0;
				for (final CSVRecord record : records) {
					index++;

					final String section = record.get("Section").toUpperCase();
					final String subject = record.get("Subject").toUpperCase();
					final int year = Integer.parseInt(record.get("Year"));
					final ExamSeason season = ExamSeason.fromCsv(record.get("Season"));
					final ExamType subtype = switch (record.get("Subtype")) {
					case "NORMAL" -> ExamType.NORMAL;
					case "REP" -> ExamType.REP;
					case "AJOU" -> ExamType.AJOU;
					default -> null;
					};
					final String name = SyncExamsController.partName(record);
					final ExamAttachmentType qualifier = switch (record.get("Qualifier").trim().toUpperCase()) {
					case "SOLUTION" -> ExamAttachmentType.SOLUTION;
					case "STATEMENT" -> ExamAttachmentType.STATEMENT;
					case "ORAL" -> ExamAttachmentType.ORAL;
					case "DATA" -> ExamAttachmentType.DATA;
					default -> null;
					};
					final String attachment = PCUtils.nullIfBlank(record.get("Attachement"));
					final String source = PCUtils.nullIfBlank(record.get("Source"));

					if (season == null) {
						emitter.send(SseEmitter.event().name("warning").data("Unknown season: " + Arrays.toString(record.values())));
						continue;
					}
					if (subtype == null) {
						emitter.send(SseEmitter.event().name("warning").data("Unknown subtype: " + Arrays.toString(record.values())));
						continue;
					}
					if (qualifier == null) {
						emitter.send(SseEmitter.event().name("warning").data("Unknown qualifier: " + Arrays.toString(record.values())));
						continue;
					}
					if (attachment == null) {
						emitter.send(
								SseEmitter.event().name("warning").data("Exam with no attachment: " + Arrays.toString(record.values())));
						continue;
					}

					final SectionData sectionData;
					final SubjectData subjectData;
					final ExamData examData;
					ExamPartData examPartData;
					final ExamAttachmentData examAttachmentData;

					try {
						sectionData = sectionDatas.computeIfAbsent(section,
								k -> allowSectionCreation ? sectionTable.loadUniqueIfExistsElseInsert(new SectionData(k))
										: sectionTable.loadUnique(new SectionData(k)));
					} catch (final NoMatchingRowException e) {
						emitter.send(SseEmitter.event().name("warning").data("Section not found: " + section));
						continue;
					}

					try {
						subjectData = subjectDatas.computeIfAbsent(section, k -> new HashMap<>())
								.computeIfAbsent(subject,
										k -> allowSubjectCreation
												? subjectTable.loadUniqueIfExistsElseInsert(new SubjectData(sectionData.getId(), k))
												: subjectTable.loadUnique(new SubjectData(sectionData.getId(), k)));
					} catch (final NoMatchingRowException e) {
						emitter.send(SseEmitter.event().name("warning").data("Subject not found: " + subject));
						continue;
					}

					examData = examTable.loadUniqueIfExistsElseInsert(new ExamData(subjectData.getId(), year, season, subtype));

					if (source != null) {
						final String[] sourceTokens = source.split(":");
						final String sourceSection = sourceTokens[0];
						final String sourceSubject = sourceTokens[1];
						final int sourceYear = Integer.parseInt(sourceTokens[2]);
						final ExamSeason sourceSeason = ExamSeason.fromCsv(sourceTokens[3]);
						final ExamType sourceSubtype = switch (sourceTokens[4]) {
						case "NORMAL" -> ExamType.NORMAL;
						case "REP" -> ExamType.REP;
						case "AJOU" -> ExamType.AJOU;
						default -> null;
						};
						final String sourceName = PCUtils.nullIfBlank(sourceTokens[5]);
						final ExamAttachmentType sourceQualifier = switch (sourceTokens[6]) {
						case "SOLUTION" -> ExamAttachmentType.SOLUTION;
						case "STATEMENT" -> ExamAttachmentType.STATEMENT;
						case "ORAL" -> ExamAttachmentType.ORAL;
						case "DATA" -> ExamAttachmentType.DATA;
						default -> null;
						};

						final ExamData parentExamData = examTable
								.bySectionSubjectYearSeasonSubtype(sourceSection, sourceSubject, sourceYear, sourceSeason, sourceSubtype);
						if (parentExamData == null) {
							emitter.send(SseEmitter.event().name("warning").data("Parent exam not found: " + source));
							continue;
						}

						examPartData = examPartTable.byExamAndPartName(parentExamData, sourceName);
						if (examPartData == null) {
							emitter.send(SseEmitter.event().name("warning").data("Parent exam part not found: " + source));
							continue;
						}

						examAttachmentData = examAttachmentTable
								.loadUniqueIfExistsElseInsert(new ExamAttachmentData(examPartData.getId(), qualifier, attachment));
						if (examAttachmentData == null) {
							emitter.send(SseEmitter.event().name("warning").data("Parent exam attachement not found: " + source));
							continue;
						}
					} else {
						examPartData = examPartTable.byExamAndPartName(examData, name);
						if (examPartData == null) {
							examPartData = examPartTable.insert(new ExamPartData(name));
						}

						examAttachmentData = examAttachmentTable
								.loadUniqueIfExistsElseInsert(new ExamAttachmentData(examPartData.getId(), qualifier, attachment));
					}

					if (record.isMapped("Date")) {
						final String rawDate = record.get("Date").strip();
						final LocalDate usageDate = rawDate.isEmpty() ? null : LocalDate.parse(rawDate);
						if (!java.util.Objects.equals(usageDate, examAttachmentData.getUsageDate())) {
							examAttachmentData.setUsageDate(usageDate);
							examAttachmentTable.update(examAttachmentData);
						}
					}
					examPartExamTable.loadIfExistsElseInsert(new ExamPartExamData(examPartData.getId(), examData.getId()));

					emitter.send(SseEmitter.event().name("progress").data(index + "/" + rowCount));
				}

				transaction.commit();
				emitter.send(SseEmitter.event().name("complete").data("CSV uploaded successfully"));

				emitter.complete();
			} catch (final Exception e) {
				SyncExamsController.log.error("Exam CSV import failed", e);
				try {
					emitter.send(SseEmitter.event().name("error").data("Error reading CSV"));
				} catch (final IOException ignored) {
				}

				emitter.completeWithError(e);
			}
		});

		return emitter;
	}

}
