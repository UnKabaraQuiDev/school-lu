package lu.kbra.school_lu.db.table;

import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Component;

import lu.kbra.pclib.db.annotations.query.Param;
import lu.kbra.pclib.db.annotations.query.Query;
import lu.kbra.pclib.db.base.DeferredDatabase;
import lu.kbra.pclib.db.table.DeferredDatabaseTable;
import lu.kbra.school_lu.db.data.UserData;

@Component
public abstract class UserTable extends DeferredDatabaseTable<UserData> {

	public UserTable(final DeferredDatabase database) {
		super(database);
	}

	@Query
	public abstract Optional<UserData> byUsername(@Param String username);

	@Query
	public abstract Optional<UserData> byEmail(@Param String email);

	@Query
	public abstract Optional<UserData> findById(@Param long id);

	@Query("""
			INSERT INTO {T:UserTable} (username, email, password_hash, enabled, last_login)
			VALUES (?, ?, ?, false, ?) ON CONFLICT DO NOTHING RETURNING *
			""")
	public abstract Optional<UserData>
			insertTemporary(@Param String username, @Param String email, @Param String passwordHash, @Param Instant lastLogin);

	@Query("""
			UPDATE {T:UserTable} SET last_login = ?, last_update = CURRENT_TIMESTAMP
			WHERE id = ? AND last_login = ? AND NOT enabled RETURNING *
			""")
	public abstract Optional<UserData> touchTemporary(@Param Instant lastLogin, @Param long id, @Param("last_login") Instant previous);

	@Query(
		"WITH expired AS (DELETE FROM {T:UserTable} WHERE NOT enabled AND password_hash LIKE '" + UserData.TEMPORARY_PREFIX
				+ "%' AND email = username || '" + UserData.TEMPORARY_DOMAIN
				+ "' AND last_login <= ? RETURNING id) SELECT count(*) FROM expired"
	)
	public abstract long deleteExpiredTemporary(@Param Instant lastLogin);

	public UserData byId(final long id) {
		return super.load(new UserData(id));
	}

	public boolean existsByUsername(final String username) {
		return this.byUsername(username).isPresent();
	}

	public boolean existsByEmail(final String email) {
		return this.byEmail(email).isPresent();
	}

}
