package lu.kbra.school_lu.service;

import java.sql.*;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import lu.kbra.school_lu.data.LogType;
import lu.kbra.school_lu.db.table.LogTable;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AuditService {
	private final LogTable logs;

	public static String actor() {
		var attributes = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
		if (attributes != null) {
			Object actor = attributes.getAttribute("audit.actor", 0);
			if (actor instanceof String value)
				return value;
		}
		var a = SecurityContextHolder.getContext().getAuthentication();
		return a == null || !a.isAuthenticated() || "anonymousUser".equals(a.getName()) ? "anonymous" : "user:" + a.getName();
	}

	public void record(LogType type, String title, String details, Long target) {
		recordAs(type, title, details, target, actor());
	}

	public void recordAs(LogType type, String title, String details, Long target, String actor) {
		try (var c = logs.getDatabase().use()) {
			write(c, type, title, details, actor, target);
		} catch (SQLException e) {
			throw new IllegalStateException("Audit persistence failed", e);
		}
	}

	public static void write(Connection c, LogType type, String title, String details, String actor, Long target) throws SQLException {
		try (var p = c.prepareStatement("INSERT INTO log(type,title,details,actor,target_user_id) VALUES (?,?,?,?,?)")) {
			p.setQueryTimeout(15);
			p.setString(1, type.name());
			p.setString(2, title);
			p.setString(3, details);
			p.setString(4, actor);
			p.setObject(5, target);
			p.executeUpdate();
		}
	}
}
