package lu.kbra.school_lu.db.table;

import org.springframework.stereotype.Component;

import lu.kbra.pclib.db.base.DeferredDatabase;
import lu.kbra.pclib.db.table.DeferredDatabaseTable;
import lu.kbra.school_lu.db.data.LogData;

@Component
public abstract class LogTable extends DeferredDatabaseTable<LogData> {
	public LogTable(DeferredDatabase database) {
		super(database);
	}
}
