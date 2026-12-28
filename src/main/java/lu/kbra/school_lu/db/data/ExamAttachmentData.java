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

	private static final int UQ_ATTACHMENT = 1;
	private static final int UQ_LOCATION = 2;

	@Column
	@PrimaryKey
	@AutoIncrement
	private Long id;

	@Column
	@Unique(ExamAttachmentData.UQ_ATTACHMENT)
	@ForeignKey(table = ExamPartTable.class, onDelete = OnAction.CASCADE, onUpdate = OnAction.CASCADE)
	private Long examPartId;

	@Column
	@Unique(ExamAttachmentData.UQ_ATTACHMENT)
	@MaxLength(16)
	private ExamAttachmentType qualifier;

	@Column
	@Unique(ExamAttachmentData.UQ_LOCATION)
	private String location;

	@Column
	@Nullable
	@Unique(3)
	@MaxLength(64)
	private String sha256;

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
