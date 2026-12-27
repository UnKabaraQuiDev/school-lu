package lu.kbra.school_lu.db.data;

import java.time.LocalDate;

import lu.kbra.pclib.db.annotations.entry.AutoIncrement;
import lu.kbra.pclib.db.annotations.entry.Column;
import lu.kbra.pclib.db.annotations.entry.ForeignKey;
import lu.kbra.pclib.db.annotations.entry.Nullable;
import lu.kbra.pclib.db.annotations.entry.PrimaryKey;
import lu.kbra.pclib.db.annotations.entry.Unique;
import lu.kbra.pclib.db.annotations.entry.def.MaxLength;
import lu.kbra.pclib.db.domain.table.ForeignKeyData.OnAction;
import lu.kbra.pclib.db.impl.DatabaseEntry;
import lu.kbra.school_lu.data.ExamAttachmentType;
import lu.kbra.school_lu.db.table.ExamPartTable;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ExamAttachmentData implements DatabaseEntry {

	@Column
	@PrimaryKey
	@AutoIncrement
	private Long id;

	@Column
	@Unique(1)
	@ForeignKey(table = ExamPartTable.class, onDelete = OnAction.CASCADE, onUpdate = OnAction.CASCADE)
	private Long examPartId;

	@Column
	@Unique(1)
	@MaxLength(16)
	private ExamAttachmentType qualifier;

	@Column
	@Unique(2)
	private String location;

	// Canonical CSV reference; symlink rows resolve this key instead of an ambiguous part-name join.
	@Column
	@Nullable
	@Unique(3)
	@MaxLength(320)
	private String indexKey;

	@Column
	@MaxLength(32)
	@Nullable
	private String language;

	@Column
	@Nullable
	private LocalDate usageDate;

	public ExamAttachmentData(final Long id) {
		this.id = id;
	}

	public ExamAttachmentData(final String location) {
		this.location = location;
	}

	public ExamAttachmentData(final Long examPartId, final ExamAttachmentType qualifier) {
		this.examPartId = examPartId;
		this.qualifier = qualifier;
	}

	public ExamAttachmentData(final Long examPartId, final ExamAttachmentType qualifier, final String location) {
		this.examPartId = examPartId;
		this.qualifier = qualifier;
		this.location = location;
	}

	public ExamAttachmentData(
			final Long examPartId,
			final ExamAttachmentType qualifier,
			final String location,
			final String language,
			final LocalDate usageDate) {
		this.examPartId = examPartId;
		this.qualifier = qualifier;
		this.location = location;
		this.language = language;
		this.usageDate = usageDate;
	}

}
