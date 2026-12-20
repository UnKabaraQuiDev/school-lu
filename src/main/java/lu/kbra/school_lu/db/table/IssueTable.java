package lu.kbra.school_lu.db.table;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import lu.kbra.pclib.db.annotations.query.Limit;
import lu.kbra.pclib.db.annotations.query.Param;
import lu.kbra.pclib.db.annotations.query.Query;
import lu.kbra.pclib.db.annotations.view.OrderBy;
import lu.kbra.pclib.db.base.DeferredDatabase;
import lu.kbra.pclib.db.table.DeferredDatabaseTable;
import lu.kbra.school_lu.db.data.IssueData;
import lu.kbra.school_lu.db.data.IssueData.Status;

@Component
public abstract class IssueTable extends DeferredDatabaseTable<IssueData> {
	public IssueTable(final DeferredDatabase database) {
		super(database);
	}

	@Query
	public abstract Optional<IssueData> byId(@Param long id);

	@Query(orderBy = { @OrderBy(value = "{M:IssueTable:id}", type = OrderBy.Type.DESC) })
	public abstract List<IssueData> byStatus(@Param(ignoreNull = true) Status status);

	@Query(retColumns = { "{F:count}({M:IssueTable:id})" })
	public abstract long countByStatus(@Param Status status);

	@Query
	public abstract List<IssueData> byNotified(@Param boolean notified, @Limit int limit);
}
