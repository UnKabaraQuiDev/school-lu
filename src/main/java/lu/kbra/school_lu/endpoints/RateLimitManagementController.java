package lu.kbra.school_lu.endpoints;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import lu.kbra.school_lu.data.UserPermissionType;
import lu.kbra.school_lu.service.IpRateLimiter;
import lu.kbra.school_lu.service.IpRateLimiter.Action;
import lu.kbra.school_lu.service.IpRateLimiter.Snapshot;
import lu.kbra.school_lu.service.IpRateLimiter.Window;
import lu.kbra.school_lu.service.ManagementAccess;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
@RequestMapping({ "/management", "/management/grafana" })
public class RateLimitManagementController {
	private final ManagementAccess access;
	private final IpRateLimiter limiter;

	@GetMapping("/rate-limits")
	public List<Snapshot> rateLimits(
			HttpServletRequest request,
			@RequestParam(defaultValue = "REQUEST") Action action,
			@RequestParam(defaultValue = "10m") String window,
			@RequestParam(defaultValue = "") String ip,
			@RequestParam(defaultValue = "") String user,
			@RequestParam(defaultValue = "12") int limit) {
		access.authorize(request, UserPermissionType.MANAGE_USER_ACCESS);
		return limiter.snapshot(action, Window.fromLabel(window), ip, user, limit);
	}
}
