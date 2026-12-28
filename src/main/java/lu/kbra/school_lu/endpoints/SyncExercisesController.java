package lu.kbra.school_lu.endpoints;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import lu.kbra.school_lu.data.CurrentUser;
import lu.kbra.school_lu.data.UserPermissionType;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.service.IndexUploadService;
import lu.kbra.school_lu.service.UserPermissionService;

@RestController
public class SyncExercisesController {

	private final UserPermissionService userPermissionService;
	private final IndexUploadService uploads;

	public SyncExercisesController(UserPermissionService userPermissionService, IndexUploadService uploads) {
		this.userPermissionService = userPermissionService;
		this.uploads = uploads;
	}

	@PostMapping("/exam-db/exercises/update-index")
	public SseEmitter updateIndex(
			@CurrentUser final UserData userData,
			@RequestParam final MultipartFile file,
			@RequestParam final boolean allowSectionCreation,
			@RequestParam final boolean allowSubjectCreation,
			@RequestParam final boolean allowExamCreation,
			@RequestParam final boolean allowExamAttachmentCreation,
			@RequestParam final boolean allowTagCreation) {

		this.userPermissionService.requireAllPermissions(userData, UserPermissionType.MANAGE_EXERCISE);

		return this.importIndex(file,
				allowSectionCreation,
				allowSubjectCreation,
				allowExamCreation,
				allowExamAttachmentCreation,
				allowTagCreation);
	}

	SseEmitter importIndex(
			final MultipartFile file,
			final boolean allowSectionCreation,
			final boolean allowSubjectCreation,
			final boolean allowExamCreation,
			final boolean allowExamAttachmentCreation,
			final boolean allowTagCreation) {
		return this.uploads.upload(file,
				true,
				allowSectionCreation,
				allowSubjectCreation,
				allowExamCreation,
				allowExamAttachmentCreation,
				allowTagCreation);
	}

}
