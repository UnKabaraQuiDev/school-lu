package lu.kbra.school_lu.service;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import lu.kbra.school_lu.data.UserPermissionType;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.db.table.UserPermissionTable;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class UserPermissionService {

	private final UserPermissionTable userPermissionTable;
	private final UserService userService;

	public EnumSet<UserPermissionType> getPermissions(final UserData userData) {
		return this.userPermissionTable.permissionsByUser(userData)
				.stream()
				.collect(Collectors.toCollection(() -> EnumSet.noneOf(UserPermissionType.class)));
	}

	public void setPermissions(final UserData userData, final Set<UserPermissionType> set) {
		java.util.Objects.requireNonNull(set);
		try (var c = this.userPermissionTable.getDatabase().use()) {
			c.setAutoCommit(false);
			try {
				UserManagementService.execute(c, "SET LOCAL lock_timeout='5s'");
				if (UserManagementService.rows(c, "SELECT id FROM \"user\" WHERE id=? FOR UPDATE", userData.getId()).isEmpty())
					throw new IllegalArgumentException("User not found");
				var before = UserManagementService.rows(c, "SELECT permission FROM user_permission WHERE user_id=?", userData.getId());
				UserManagementService.execute(c, "DELETE FROM user_permission WHERE user_id=?", userData.getId());
				for (var permission : set)
					UserManagementService.execute(c,
							"INSERT INTO user_permission(user_id,permission) VALUES (?,?)",
							userData.getId(),
							permission.name());
				AuditService.write(c,
						lu.kbra.school_lu.data.LogType.PERMISSION_CHANGED,
						"Permissions replaced",
						"before=" + before + ", after=" + set,
						AuditService.actor(),
						userData.getId());
				c.commit();
			} catch (Exception e) {
				c.rollback();
				throw e;
			} finally {
				c.setAutoCommit(true);
			}
		} catch (java.sql.SQLException e) {
			throw new IllegalStateException("Permission update failed", e);
		}
	}

	public void requireAnyPermission(final UserData userData, final UserPermissionType... permissions) {
		final Set<UserPermissionType> perms = this.getPermissions(userData);

		if (!Arrays.stream(permissions).anyMatch(perms::contains)) {
			UserPermissionService.log.info("Permission refused for user: {}, required any of: {}, got: {}",
					userData.getUsername(),
					Arrays.toString(permissions),
					perms);

			throw new AccessDeniedException("Permission refused, required any of: " + Arrays.toString(permissions) + ", got: " + perms);
		}
	}

	public void requireAllPermissions(final UserData userData, final UserPermissionType... permissions) {
		final Set<UserPermissionType> perms = this.getPermissions(userData);

		if (!Arrays.stream(permissions).allMatch(perms::contains)) {
			UserPermissionService.log.info("Permission refused for user: {}, required all of: {}, got: {}",
					userData.getUsername(),
					Arrays.toString(permissions),
					perms);

			throw new AccessDeniedException("Permission refused, required all of: " + Arrays.toString(permissions) + ", got: " + perms);
		}
	}

}
