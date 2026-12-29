package lu.kbra.school_lu.endpoints;

import java.time.Instant;
import java.util.*;

import org.springframework.web.bind.annotation.*;

import lu.kbra.school_lu.data.*;
import lu.kbra.school_lu.service.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping({ "/management", "/management/grafana" })
public class UserManagementController {
	private final ManagementAccess access;
	private final UserManagementService management;

	public record AccessChange(@NotNull Boolean enabled) {
	}

	public record PermissionChange(@NotNull UserPermissionType permission, @NotNull Boolean grant) {
	}

	public record HistoryChange(@NotNull ExerciseStatus status, Instant timestamp) {
	}

	@GetMapping("/users")
	public List<Map<String, Object>> users(
			HttpServletRequest request,
			@RequestParam(defaultValue = "") String query,
			@RequestParam(defaultValue = "ALL") String kind,
			@RequestParam(defaultValue = "0") int offset,
			@RequestParam(defaultValue = "50") int limit) {
		return management.search(query, kind, offset, limit, access.authorize(request, UserPermissionType.MANAGE_USER_ACCESS));
	}

	@PostMapping("/users/{id}/access")
	public Map<String, Object> access(HttpServletRequest request, @PathVariable long id, @Valid @RequestBody AccessChange change) {
		management.access(id, change.enabled(), access.authorize(request, UserPermissionType.MANAGE_USER_ACCESS));
		return Map.of("id", id, "enabled", change.enabled());
	}

	@GetMapping("/users/{id}/permissions")
	public List<Map<String, Object>> permissions(HttpServletRequest request, @PathVariable long id) {
		return management.permissions(id, access.authorize(request, UserPermissionType.MANAGE_USER_PERMISSION));
	}

	@PostMapping("/users/{id}/permissions")
	public Map<String, Object> permission(HttpServletRequest request, @PathVariable long id, @Valid @RequestBody PermissionChange change) {
		management
				.permission(id, change.permission(), change.grant(), access.authorize(request, UserPermissionType.MANAGE_USER_PERMISSION));
		return Map.of("updated", true);
	}

	@GetMapping("/users/{id}/history")
	public List<Map<String, Object>> history(
			HttpServletRequest request,
			@PathVariable long id,
			@RequestParam(defaultValue = "0") int offset,
			@RequestParam(defaultValue = "100") int limit) {
		return management.history(id, offset, limit, access.authorize(request, UserPermissionType.MANAGE_USER_ACCESS));
	}

	@PostMapping("/users/{id}/history/{exerciseId}")
	public Map<String, Object> history(
			HttpServletRequest request,
			@PathVariable long id,
			@PathVariable long exerciseId,
			@Valid @RequestBody HistoryChange change) {
		management.history(id,
				exerciseId,
				change.status(),
				change.timestamp(),
				false,
				access.authorize(request, UserPermissionType.MANAGE_USER_CONFIG));
		return Map.of("updated", true);
	}

	@GetMapping("/users/{id}/history-entry/{exerciseId}")
	public List<Map<String, Object>> historyEntry(HttpServletRequest request, @PathVariable long id, @PathVariable long exerciseId) {
		return management.historyEntry(id, exerciseId, access.authorize(request, UserPermissionType.MANAGE_USER_ACCESS));
	}

	@PostMapping("/users/{id}/history/{exerciseId}/remove")
	public Map<String, Object> remove(HttpServletRequest request, @PathVariable long id, @PathVariable long exerciseId) {
		management.history(id, exerciseId, null, null, true, access.authorize(request, UserPermissionType.MANAGE_USER_CONFIG));
		return Map.of("removed", true);
	}

	@GetMapping("/logs")
	public List<Map<String, Object>> logs(
			HttpServletRequest request,
			@RequestParam(defaultValue = "0") long userId,
			@RequestParam(defaultValue = "0") int offset,
			@RequestParam(defaultValue = "100") int limit) {
		access.authorize(request, UserPermissionType.MANAGE_USER_ACCESS);
		return management.logs(userId, offset, limit);
	}
}
