package lu.kbra.school_lu.endpoints;

import java.time.Clock;
import java.util.Objects;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import lu.kbra.school_lu.data.CurrentUser;
import lu.kbra.school_lu.data.UserPermissionType;
import lu.kbra.school_lu.db.data.IssueData;
import lu.kbra.school_lu.db.data.IssueData.Kind;
import lu.kbra.school_lu.db.data.IssueData.Status;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.db.table.IssueTable;
import lu.kbra.school_lu.service.IpRateLimiter;
import lu.kbra.school_lu.service.UserPermissionService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/issues")
@RequiredArgsConstructor
public class IssueController {
	private final IssueTable issues;
	private final Clock clock;
	private final IpRateLimiter limiter;
	private final UserPermissionService permissions;

	public record Report(
			@NotBlank @Size(max = 300) @Pattern(regexp = "[\\p{L}0-9_./%-]+") String reference,
			@NotNull Kind kind,
			@Size(max = 240) String message,
			@Size(max = 700) String comment) {
	}

	public record Receipt(long id, Status status) {
	}

	public record ChangeStatus(@NotNull Status status) {
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public Receipt submit(@Valid @RequestBody Report request, HttpServletRequest http, HttpServletResponse response) {
		limiter.check(http, response, IpRateLimiter.Action.REPORT);
		String message = Objects.requireNonNullElse(request.message(), "").strip();
		String comment = Objects.requireNonNullElse(request.comment(), "").strip();
		if ((request.kind() == Kind.OTHER && message.isEmpty()) || message.contains("\0") || comment.contains("\0")) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		IssueData issue = new IssueData();
		issue.setReference(request.reference());
		issue.setKind(request.kind());
		issue.setMessage(message);
		issue.setComment(comment);
		issue.setStatus(Status.SUBMITTED);
		issue.setSubmittedAt(clock.instant());
		IssueData saved = issues.insertAndReload(issue);
		return new Receipt(saved.getId(), saved.getStatus());
	}

	@PatchMapping("/{id}")
	public Receipt update(@CurrentUser UserData user, @PathVariable long id, @Valid @RequestBody ChangeStatus change) {
		permissions.requireAllPermissions(user, UserPermissionType.MANAGE_EXAM);
		synchronized (issues) {
			IssueData issue = issues.byId(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
			issue.setStatus(change.status());
			issues.update(issue);
			return new Receipt(id, issue.getStatus());
		}
	}
}
