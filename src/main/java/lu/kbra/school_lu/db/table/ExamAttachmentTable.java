package lu.kbra.school_lu.db.table;

import java.util.Optional;

import org.springframework.stereotype.Component;

import lu.kbra.pclib.db.annotations.entry.Nullable;
import lu.kbra.pclib.db.annotations.query.Param;
import lu.kbra.pclib.db.annotations.query.Query;
import lu.kbra.pclib.db.annotations.view.Table;
import lu.kbra.pclib.db.base.DeferredDatabase;
import lu.kbra.pclib.db.table.DeferredDatabaseTable;
import lu.kbra.school_lu.data.ExamAttachmentType;
import lu.kbra.school_lu.db.data.ExamAttachmentData;
import lu.kbra.school_lu.db.data.ExamData;

@Component
public abstract class ExamAttachmentTable extends DeferredDatabaseTable<ExamAttachmentData> {

	public ExamAttachmentTable(final DeferredDatabase database) {
		super(database);
	}

	public Optional<ExamAttachmentData> byIndexKey(final String indexKey) {
		// Use the transaction-bound table, including canonical rows inserted earlier in this import.
		final ExamAttachmentData key = new ExamAttachmentData();
		key.setIndexKey(indexKey);
		return this.loadUniqueIfExists(key);
	}

	@Query(distinct = true, retColumns = { "{M:examPartId}" })
	public abstract Optional<Long> partIdByIndexKeyLike(@Param(value = "{M:indexKey}", comparator = "LIKE") String pattern);

	@Query(
			distinct = true,
			tables = {
					@Table(typeName = ExamPartTable.class),
					@Table(typeName = ExamPartExamTable.class),
					@Table(typeName = ExamTable.class) }
	)
	public abstract ExamAttachmentData byExamAndPartNameAndQualifier(
			@Param ExamData exam,
			@Param("{M:ExamPartTable:name}") @Nullable String partName,
			@Param ExamAttachmentType qualifier);

}
