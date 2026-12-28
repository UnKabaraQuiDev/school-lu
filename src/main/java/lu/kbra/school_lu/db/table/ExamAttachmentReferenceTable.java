package lu.kbra.school_lu.db.table;

import org.springframework.stereotype.Component;

import lu.kbra.pclib.db.base.DeferredDatabase;
import lu.kbra.pclib.db.table.DeferredDatabaseTable;
import lu.kbra.school_lu.db.data.ExamAttachmentReferenceData;

@Component
public abstract class ExamAttachmentReferenceTable extends DeferredDatabaseTable<ExamAttachmentReferenceData> {
	public ExamAttachmentReferenceTable(DeferredDatabase database) {
		super(database);
	}
}
