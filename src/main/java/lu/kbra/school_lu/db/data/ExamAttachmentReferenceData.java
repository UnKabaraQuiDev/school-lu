package lu.kbra.school_lu.db.data;

import lu.kbra.pclib.db.annotations.entry.*;
import lu.kbra.pclib.db.annotations.entry.def.MaxLength;
import lu.kbra.pclib.db.impl.DatabaseEntry;
import lu.kbra.school_lu.db.table.ExamAttachmentTable;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ExamAttachmentReferenceData implements DatabaseEntry {
	@Column
	@PrimaryKey
	@MaxLength(1024)
	private String reference;
	@Column
	@ForeignKey(table = ExamAttachmentTable.class)
	private Long examAttachmentId;
}
