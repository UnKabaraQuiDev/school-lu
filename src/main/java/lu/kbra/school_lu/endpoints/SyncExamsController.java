package lu.kbra.school_lu.endpoints;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.apache.commons.csv.CSVRecord;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import lu.kbra.pclib.PCUtils;
import lu.kbra.school_lu.data.CurrentUser;
import lu.kbra.school_lu.data.ExamSeason;
import lu.kbra.school_lu.data.UserPermissionType;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.service.IndexUploadService;
import lu.kbra.school_lu.service.UserPermissionService;

@RestController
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

	private final UserPermissionService userPermissionService;
	private final IndexUploadService uploads;

	public SyncExamsController(UserPermissionService userPermissionService, IndexUploadService uploads) {
		this.userPermissionService = userPermissionService;
		this.uploads = uploads;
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
		return this.uploads.upload(file, false, allowSectionCreation, allowSubjectCreation);
	}

}
