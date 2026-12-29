package lu.kbra.school_lu.endpoints;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.List;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

@RestController
@RequestMapping("/issues")
public class IssueController {
	private final IssueTable issues;
	private final Clock clock;
	private final IpRateLimiter limiter;
	private final UserPermissionService permissions;
	private final String grafanaKey;
	private final String grafanaUser;

	public IssueController(
			final IssueTable issues,
			final Clock clock,
			final IpRateLimiter limiter,
			final UserPermissionService permissions,
			@Value("${app.grafana.issue-key:}") final String grafanaKey,
			@Value("${app.grafana.issue-user:}") final String grafanaUser) {
		this.issues = issues;
		this.clock = clock;
		this.limiter = limiter;
		this.permissions = permissions;
		this.grafanaKey = grafanaKey;
		this.grafanaUser = grafanaUser;
	}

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
	public Receipt submit(@Valid @RequestBody final Report request, final HttpServletRequest http, final HttpServletResponse response) {
		this.limiter.check(http, response, IpRateLimiter.Action.REPORT);
		final String message = Objects.requireNonNullElse(request.message(), "").strip();
		final String comment = Objects.requireNonNullElse(request.comment(), "").strip();
		if (request.kind() == Kind.OTHER && message.isEmpty() || message.contains("\0") || comment.contains("\0")) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		}
		final IssueData issue = new IssueData();
		issue.setReference(request.reference());
		issue.setKind(request.kind());
		issue.setMessage(message);
		issue.setComment(comment);
		issue.setStatus(Status.SUBMITTED);
		issue.setSubmittedAt(this.clock.instant());
		final IssueData saved = this.issues.insertAndReload(issue);
		return new Receipt(saved.getId(), saved.getStatus());
	}

	@GetMapping
	public List<IssueData> list(@CurrentUser final UserData user, @RequestParam(required = false) final Status status) {
		this.permissions.requireAllPermissions(user, UserPermissionType.MANAGE_ISSUE);
		return this.issues.byStatus(status);
	}

	@GetMapping({ "/grafana", "/grafana/", "/grafana/list" })
	public List<IssueData> grafanaList(
			@RequestHeader(value = "X-Issue-Management-Key", required = false) final String key,
			@RequestHeader(value = "X-Grafana-User", required = false) final String user,
			@RequestParam(defaultValue = "ALL") final String status) {
		this.authorizeGrafana(key, user);
		try {
			return this.issues.byStatus("ALL".equals(status) ? null : Status.valueOf(status));
		} catch (final IllegalArgumentException e) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid issue status");
		}
	}

	@PostMapping("/grafana/{id}/status")
	public Receipt grafanaUpdate(
			@RequestHeader(value = "X-Issue-Management-Key", required = false) final String key,
			@RequestHeader(value = "X-Grafana-User", required = false) final String user,
			@PathVariable final long id,
			@Valid @RequestBody final ChangeStatus change) {
		this.authorizeGrafana(key, user);
		return this.updateStatus(id, change.status());
	}

	private void authorizeGrafana(final String key, final String user) {
		if (this.grafanaKey.isBlank() || key == null
				|| !MessageDigest.isEqual(this.grafanaKey.getBytes(StandardCharsets.UTF_8), key.getBytes(StandardCharsets.UTF_8))
				|| this.grafanaUser.isBlank() || !this.grafanaUser.equals(user)) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		}
		var context = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
		if (context != null)
			context.setAttribute("audit.actor", "grafana:" + user, 0);

	}

	@PatchMapping("/{id}")
	public Receipt update(@CurrentUser final UserData user, @PathVariable final long id, @Valid @RequestBody final ChangeStatus change) {
		this.permissions.requireAllPermissions(user, UserPermissionType.MANAGE_ISSUE);
		return this.updateStatus(id, change.status());
	}

	private Receipt updateStatus(final long id, final Status status) {
		synchronized (this.issues) {
			final IssueData issue = this.issues.byId(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
			issue.setStatus(status);
			this.issues.update(issue);
			return new Receipt(id, issue.getStatus());
		}
	}
}
