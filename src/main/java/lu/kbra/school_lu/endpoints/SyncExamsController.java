package lu.kbra.school_lu.endpoints;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
import lu.kbra.school_lu.service.IndexAttachmentResolver;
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

	static String reference(final CSVRecord record) {
		final String name = partName(record);
		return normalizeReference(String.join(":",
				record.get("Section"),
				record.get("Subject"),
				record.get("Year"),
				record.get("Season"),
				record.get("Subtype"),
				name == null ? "" : name,
				record.get("Qualifier")));
	}

	static String normalizeReference(final String reference) {
		final String[] tokens = reference.split(":", -1);
		if (tokens.length != 7) {
			throw new IllegalArgumentException("Invalid source reference: " + reference);
		}
		tokens[0] = tokens[0].toUpperCase(Locale.ROOT);
		tokens[1] = tokens[1].toUpperCase(Locale.ROOT);
		tokens[6] = tokens[6].trim().toUpperCase(Locale.ROOT);
		final ExamSeason season = ExamSeason.fromCsv(tokens[3]);
		if (season != null) {
			tokens[3] = season.name();
		}
		return String.join(":", tokens);
	}

	static String sourceLocation(final String source, final Map<String, CSVRecord> records) {
		String key = normalizeReference(source);
		final Set<String> seen = new HashSet<>();
		while (seen.add(key)) {
			final CSVRecord record = records.get(key);
			if (record == null) {
				return null; // Partial uploads can still resolve a previously imported source below.
			}
			if (record.get("Source").isBlank()) {
				return PCUtils.nullIfBlank(record.get("Attachement"));
			}
			key = normalizeReference(record.get("Source"));
		}
		throw new IllegalArgumentException("Cyclic source reference: " + source);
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
				final Map<String, CSVRecord> recordsByReference = new HashMap<>();
				final Map<String, List<String>> locationsByPart = new HashMap<>();
				final Map<String, ExamPartData> partsByReference = new HashMap<>();
				for (final CSVRecord row : records) {
					final String key = reference(row);
					recordsByReference.put(key, row);
					if (row.get("Source").isBlank()) {
						locationsByPart.computeIfAbsent(key.substring(0, key.lastIndexOf(':')), ignored -> new ArrayList<>())
								.add(row.get("Attachement"));
					}
				}

				final Map<String, SectionData> sectionDatas = new HashMap<>();
				final Map<String, Map<String, SubjectData>> subjectDatas = new HashMap<>();

				final SectionTable sectionTable = transaction.use(this.sectionTable);
				final SubjectTable subjectTable = transaction.use(this.subjectTable);
				final ExamTable examTable = transaction.use(this.examTable);
				final ExamPartExamTable examPartExamTable = transaction.use(this.examPartExamTable);
				final ExamPartTable examPartTable = transaction.use(this.examPartTable);
				final ExamAttachmentTable examAttachmentTable = transaction.use(this.examAttachmentTable);
				final IndexAttachmentResolver attachmentResolver = new IndexAttachmentResolver(examPartTable, examAttachmentTable);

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
						final String sourceLocation = sourceLocation(source, recordsByReference);
						if (sourceLocation != null) {
							// Resolve the real PDF, including rows inserted in this transaction. A shared
							// part's name can occur more than once among an exam's linked parts.
							examAttachmentData = examAttachmentTable.loadUniqueIfExists(new ExamAttachmentData(sourceLocation))
									.orElse(null);
						} else {
							final String[] tokens = normalizeReference(source).split(":", -1);
							final ExamData parent = examTable.bySectionSubjectYearSeasonSubtype(tokens[0],
									tokens[1],
									Integer.parseInt(tokens[2]),
									ExamSeason.fromCsv(tokens[3]),
									ExamType.valueOf(tokens[4]));
							examAttachmentData = parent == null ? null
									: examAttachmentTable.byExamAndPartNameAndQualifier(parent,
											PCUtils.nullIfBlank(tokens[5]),
											ExamAttachmentType.valueOf(tokens[6]));
						}
						if (examAttachmentData == null) {
							emitter.send(SseEmitter.event().name("warning").data("Source attachment not found: " + source));
							continue;
						}
						examPartData = examPartTable.load(new ExamPartData(examAttachmentData.getExamPartId()));
					} else {
						final String key = reference(record);
						final String partKey = key.substring(0, key.lastIndexOf(':'));
						final ExamAttachmentData existing = examAttachmentTable.loadUniqueIfExists(new ExamAttachmentData(attachment))
								.orElse(null);
						if (existing != null) {
							// Location is globally unique: keep the document's actual owning part.
							examAttachmentData = existing;
							examPartData = examPartTable.load(new ExamPartData(existing.getExamPartId()));
						} else {
							examPartData = partsByReference.get(partKey);
							if (examPartData == null) {
								// Another qualifier may already identify this part, even if this PDF was renamed.
								for (final String sibling : locationsByPart.get(partKey)) {
									final ExamAttachmentData known = examAttachmentTable.loadUniqueIfExists(new ExamAttachmentData(sibling))
											.orElse(null);
									if (known != null) {
										examPartData = examPartTable.load(new ExamPartData(known.getExamPartId()));
										break;
									}
								}
							}
							if (examPartData == null) {
								examPartData = examPartTable.byExamAndPartName(examData, name);
								if (examPartData == null) {
									examPartData = examPartTable.insert(new ExamPartData(name));
								}
							}
							final ExamAttachmentData slot = examAttachmentTable
									.loadUniqueIfExists(new ExamAttachmentData(examPartData.getId(), qualifier))
									.orElse(null);
							if (slot == null) {
								examAttachmentData = examAttachmentTable
										.insert(new ExamAttachmentData(examPartData.getId(), qualifier, attachment));
							} else {
								slot.setLocation(attachment);
								examAttachmentData = examAttachmentTable.update(slot);
							}
						}
						partsByReference.put(partKey, examPartData);
					}
					examPartData = examPartTable.load(new ExamPartData(examAttachmentData.getExamPartId()));

					if (source == null && record.isMapped("Date")) {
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
