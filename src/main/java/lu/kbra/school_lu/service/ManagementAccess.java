package lu.kbra.school_lu.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import lu.kbra.school_lu.data.UserPermissionType;

import jakarta.servlet.http.HttpServletRequest;

@Service
public class ManagementAccess {
	private final String key, admin;
	private final UserService users;
	private final UserPermissionService permissions;

	public ManagementAccess(
			@Value("${app.grafana.issue-key:}") String key,
			@Value("${app.grafana.issue-user:}") String admin,
			UserService users,
			UserPermissionService permissions) {
		this.key = key;
		this.admin = admin;
		this.users = users;
		this.permissions = permissions;
	}

	public String authorize(HttpServletRequest request, UserPermissionType required) {
		if (request.getRequestURI().startsWith(request.getContextPath() + "/management/grafana")) {
			String supplied = request.getHeader("X-Issue-Management-Key"), actor = request.getHeader("X-Grafana-User");
			if (key.isBlank() || admin.isBlank() || supplied == null
					|| !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))
					|| !admin.equals(actor))
				throw new ResponseStatusException(HttpStatus.FORBIDDEN);
			request.setAttribute("audit.actor", "grafana:" + actor);
			return "grafana:" + actor;
		}
		var auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName()))
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		var user = users.get(auth);
		if (!user.isEnabled() || user.isSuspended())
			throw new ResponseStatusException(HttpStatus.FORBIDDEN);
		permissions.requireAllPermissions(user, UserPermissionType.MANAGE_USER_ACCESS);
		permissions.requireAllPermissions(user, required);
		return "user:" + user.getId();
	}
}
