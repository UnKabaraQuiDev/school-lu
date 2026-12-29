package lu.kbra.school_lu.service;

import java.sql.*;
import java.time.Instant;
import java.util.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import lu.kbra.school_lu.data.*;
import lu.kbra.school_lu.db.table.UserTable;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class UserManagementService {
	private final UserTable users;
	private static final String TEMP = "(u.password_hash LIKE '!temporary:%' AND u.email=u.username || '@school-lu.kbra.lu')";

	static List<Map<String, Object>> rows(Connection c, String sql, Object... args) throws SQLException {
		try (var p = c.prepareStatement(sql)) {
			p.setQueryTimeout(15);
			for (int i = 0; i < args.length; i++)
				p.setObject(i + 1, args[i]);
			try (var r = p.executeQuery()) {
				var result = new ArrayList<Map<String, Object>>();
				var meta = r.getMetaData();
				while (r.next()) {
					var row = new LinkedHashMap<String, Object>();
					for (int i = 1; i <= meta.getColumnCount(); i++) {
						Object value = r.getObject(i);
						if (value instanceof Timestamp t)
							value = t.toInstant().toString();
						row.put(meta.getColumnLabel(i), value);
					}
					result.add(row);
				}
				return result;
			}
		}
	}

	static void execute(Connection c, String sql, Object... args) throws SQLException {
		try (var p = c.prepareStatement(sql)) {
			p.setQueryTimeout(15);
			for (int i = 0; i < args.length; i++)
				p.setObject(i + 1, args[i]);
			p.executeUpdate();
		}
	}

	public List<Map<String, Object>> search(String query, String kind, int offset, int limit, String actor) {
		if (!Set.of("ALL", "REGISTERED", "TEMPORARY").contains(kind))
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid account kind");
		if (query.length() > 320 || offset < 0 || limit < 1 || limit > 200)
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		String pattern = "%" + query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
		try (var c = users.getDatabase().use()) {
			var result = rows(c,
					"SELECT u.id,u.username,u.email,u.username || ' (#' || u.id::text || ') — ' || u.email AS label,"
							+ "(SELECT count(*) FROM user_exercise WHERE user_id=u.id) AS \"historyCount\",CASE WHEN " + TEMP
							+ " THEN 'TEMPORARY' ELSE 'REGISTERED' END AS kind," + "(NOT u.suspended AND (u.enabled OR " + TEMP
							+ ")) AS enabled,u.created_at AS \"createdAt\",u.last_login AS \"lastLogin\"," + "CASE WHEN " + TEMP
							+ " THEN u.last_login + interval '30 days' END AS \"expiresAt\","
							+ "COALESCE((SELECT string_agg(permission,', ' ORDER BY permission) FROM user_permission WHERE user_id=u.id),'') AS permissions "
							+ "FROM \"user\" u WHERE (u.username ILIKE ? OR u.email ILIKE ?) AND (?='ALL' OR (?='TEMPORARY')=" + TEMP
							+ ") ORDER BY u.id DESC LIMIT ? OFFSET ?",
					pattern,
					pattern,
					kind,
					kind,
					limit,
					offset);
			AuditService.write(c, LogType.GRAFANA_READ, "Users searched", "kind=" + kind + ", returned=" + result.size(), actor, null);
			return result;
		} catch (SQLException e) {
			throw failure(e);
		}
	}

	private static Map<String, Object> target(Connection c, long id) throws SQLException {
		var result = rows(c,
				"SELECT id,username,enabled,suspended,(password_hash LIKE '!temporary:%' AND email=username || '@school-lu.kbra.lu') AS temporary FROM \"user\" WHERE id=? FOR UPDATE",
				id);
		if (result.isEmpty())
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
		return result.getFirst();
	}

	@FunctionalInterface
	interface Change {
		String run(Connection c) throws SQLException;
	}

	private void change(long user, String actor, LogType type, String title, Change change) {
		try (var c = users.getDatabase().use()) {
			c.setAutoCommit(false);
			try {
				execute(c, "SET LOCAL lock_timeout='5s'");
				target(c, user);
				String detail = change.run(c);
				AuditService.write(c, type, title, detail, actor, user);
				c.commit();
			} catch (Exception e) {
				c.rollback();
				throw e;
			} finally {
				c.setAutoCommit(true);
			}
		} catch (SQLException e) {
			throw failure(e);
		}
	}

	public void access(long id, boolean enabled, String actor) {
		change(id, actor, LogType.ACCOUNT_ACCESS_CHANGED, enabled ? "Account enabled" : "Account disabled", c -> {
			var before = target(c, id);
			boolean temporary = Boolean.TRUE.equals(before.get("temporary"));
			execute(c,
					"UPDATE \"user\" SET enabled=?,suspended=?,last_update=current_timestamp WHERE id=?",
					temporary ? false : enabled,
					!enabled,
					id);
			return "userId=" + id + ", temporary=" + temporary + ", beforeEnabled=" + before.get("enabled") + ", beforeSuspended="
					+ before.get("suspended") + ", enabled=" + enabled;
		});
	}

	public List<Map<String, Object>> permissions(long id, String actor) {
		if (id == 0)
			return List.of();
		try (var c = users.getDatabase().use()) {
			if (rows(c, "SELECT id FROM \"user\" WHERE id=?", id).isEmpty())
				throw new ResponseStatusException(HttpStatus.NOT_FOUND);
			Set<String> granted = new HashSet<>();
			for (var r : rows(c, "SELECT permission FROM user_permission WHERE user_id=?", id))
				granted.add((String) r.get("permission"));
			var result = new ArrayList<Map<String, Object>>();
			for (var p : UserPermissionType.values())
				result.add(Map.of("userId", id, "permission", p.name(), "granted", granted.contains(p.name())));
			AuditService.write(c, LogType.GRAFANA_READ, "Permissions viewed", "userId=" + id, actor, id);
			return result;
		} catch (SQLException e) {
			throw failure(e);
		}
	}

	public void permission(long id, UserPermissionType permission, boolean grant, String actor) {
		change(id, actor, LogType.PERMISSION_CHANGED, grant ? "Permission granted" : "Permission revoked", c -> {
			boolean before = !rows(c, "SELECT permission FROM user_permission WHERE user_id=? AND permission=?", id, permission.name())
					.isEmpty();
			if (grant)
				execute(c, "INSERT INTO user_permission(user_id,permission) VALUES (?,?) ON CONFLICT DO NOTHING", id, permission.name());
			else
				execute(c, "DELETE FROM user_permission WHERE user_id=? AND permission=?", id, permission.name());
			return "userId=" + id + ", permission=" + permission + ", before=" + before + ", granted=" + grant;
		});
	}

	public List<Map<String, Object>> history(long user, int offset, int limit, String actor) {
		if (offset < 0 || limit < 1 || limit > 200)
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		if (user == 0)
			return List.of();
		try (var c = users.getDatabase().use()) {
			if (rows(c, "SELECT id FROM \"user\" WHERE id=?", user).isEmpty())
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
			var result = rows(c,
					"SELECT h.user_id AS \"userId\",h.exercise_id AS \"exerciseId\",h.status,h.timestamp,e.exercise_index AS \"exerciseIndex\",p.name AS \"partName\","
							+ "(SELECT string_agg(DISTINCT s.name || '/' || sub.name || '/' || exam.year::text || '/' || exam.season || '/' || exam.subtype,', ') "
							+ "FROM exam_part_exam link JOIN exam ON exam.id=link.exam_id JOIN subject sub ON sub.id=exam.subject_id JOIN section s ON s.id=sub.section_id WHERE link.exam_part_id=p.id) AS exams "
							+ "FROM user_exercise h JOIN exercise e ON e.id=h.exercise_id JOIN exam_part p ON p.id=e.exam_part_id WHERE h.user_id=? ORDER BY h.timestamp DESC,h.exercise_id LIMIT ? OFFSET ?",
					user,
					limit,
					offset);
			AuditService.write(c,
					LogType.GRAFANA_READ,
					"Exercise history viewed",
					"userId=" + user + ", returned=" + result.size(),
					actor,
					user);
			return result;
		} catch (SQLException e) {
			throw failure(e);
		}
	}

	public void history(long user, long exercise, ExerciseStatus status, Instant timestamp, boolean remove, String actor) {
		change(user, actor, LogType.HISTORY_CHANGED, remove ? "History entry removed" : "History entry updated", c -> {
			var before = rows(c, "SELECT status,timestamp FROM user_exercise WHERE user_id=? AND exercise_id=?", user, exercise);
			if (remove)
				execute(c, "DELETE FROM user_exercise WHERE user_id=? AND exercise_id=?", user, exercise);
			else {
				if (rows(c, "SELECT id FROM exercise WHERE id=?", exercise).isEmpty())
					throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Exercise not found");
				execute(c,
						"INSERT INTO user_exercise(user_id,exercise_id,status,timestamp) VALUES (?,?,?,?) ON CONFLICT(user_id,exercise_id) DO UPDATE SET status=EXCLUDED.status,timestamp=EXCLUDED.timestamp",
						user,
						exercise,
						status.name(),
						Timestamp.from(timestamp == null ? Instant.now() : timestamp));
			}
			var after = rows(c, "SELECT status,timestamp FROM user_exercise WHERE user_id=? AND exercise_id=?", user, exercise);
			return "userId=" + user + ", exerciseId=" + exercise + ", before=" + before + ", after=" + after;
		});
	}

	public List<Map<String, Object>> historyEntry(long user, long exercise, String actor) {
		if (user == 0 || exercise == 0)
			return List.of();
		try (var c = users.getDatabase().use()) {
			if (rows(c, "SELECT id FROM \"user\" WHERE id=?", user).isEmpty())
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found");
			var result = rows(c,
					"SELECT e.id AS \"exerciseId\",e.exercise_index AS \"exerciseIndex\",p.name AS \"partName\",h.status,h.timestamp FROM exercise e JOIN exam_part p ON p.id=e.exam_part_id LEFT JOIN user_exercise h ON h.exercise_id=e.id AND h.user_id=? WHERE e.id=?",
					user,
					exercise);
			if (result.isEmpty())
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Exercise not found");
			AuditService.write(c, LogType.GRAFANA_READ, "History entry viewed", "userId=" + user + ", exerciseId=" + exercise, actor, user);
			return result;
		} catch (SQLException e) {
			throw failure(e);
		}
	}

	public List<Map<String, Object>> logs(long user, int offset, int limit) {
		if (offset < 0 || limit < 1 || limit > 200)
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		try (var c = users.getDatabase().use()) {
			return rows(c,
					"SELECT id,timestamp,type,title,details,actor,target_user_id AS \"targetUserId\" FROM log WHERE (?=0 OR target_user_id=?) ORDER BY id DESC LIMIT ? OFFSET ?",
					user,
					user,
					limit,
					offset);
		} catch (SQLException e) {
			throw failure(e);
		}
	}

	private static RuntimeException failure(SQLException e) {
		return new IllegalStateException("Management operation failed", e);
	}
}
