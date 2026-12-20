package lu.kbra.school_lu.db.table;

import java.time.Instant;
import java.util.List;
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

	private static final String TEMPORARY = "NOT {M:UserTable:enabled} AND {M:UserTable:passwordHash} LIKE '" + UserData.TEMPORARY_PREFIX
			+ "%' AND {M:UserTable:email} = {M:UserTable:username} || '" + UserData.TEMPORARY_DOMAIN + "'";

	@Query(retColumns = { "{F:count}({M:UserTable:id})" }, condition = TEMPORARY)
	public abstract long countTemporary();

	@Query(retColumns = { "{F:count}({M:UserTable:id})" }, condition = "NOT (" + TEMPORARY + ")")
	public abstract long countRegistered();

	@Query
	public abstract Optional<UserData> byUsername(@Param String username);

	@Query
	public abstract Optional<UserData> byEmail(@Param String email);

	@Query(condition = "NOT {M:UserTable:enabled}")
	public abstract List<UserData> inactiveSince(@Param(comparator = "<=") Instant lastLogin);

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
