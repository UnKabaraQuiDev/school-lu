package lu.kbra.school_lu.endpoints;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/ci/index")
public class CiIndexController {
	private final String key;
	private final SyncExamsController exams;
	private final SyncExercisesController exercises;

	public CiIndexController(@Value("${app.index.sync-key:}") String key, SyncExamsController exams, SyncExercisesController exercises) {
		this.key = key;
		this.exams = exams;
		this.exercises = exercises;
	}

	private void authorize(String supplied) {
		if (key.isBlank() || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		}
	}

	@PostMapping("/exams")
	public SseEmitter exams(@RequestHeader("X-Index-Sync-Key") String supplied, @RequestParam MultipartFile file) {
		authorize(supplied);
		return exams.importIndex(file, true, true);
	}

	@PostMapping("/exercises")
	public SseEmitter exercises(@RequestHeader("X-Index-Sync-Key") String supplied, @RequestParam MultipartFile file) {
		authorize(supplied);
		return exercises.importIndex(file, true, true, true, true, true);
	}
}
