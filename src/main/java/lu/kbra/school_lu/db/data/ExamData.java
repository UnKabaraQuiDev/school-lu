package lu.kbra.school_lu.db.data;

import lu.kbra.pclib.PCUtils;
import lu.kbra.pclib.db.annotations.entry.AutoIncrement;
import lu.kbra.pclib.db.annotations.entry.Column;
import lu.kbra.pclib.db.annotations.entry.ForeignKey;
import lu.kbra.pclib.db.annotations.entry.PrimaryKey;
import lu.kbra.pclib.db.annotations.entry.Unique;
import lu.kbra.pclib.db.domain.table.ForeignKeyData.OnAction;
import lu.kbra.pclib.db.impl.DatabaseEntry;
import lu.kbra.school_lu.data.ExamSeason;
import lu.kbra.school_lu.data.ExamType;
import lu.kbra.school_lu.db.table.SubjectTable;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ExamData implements DatabaseEntry {

	private static final int UQ_EXAM = 1;

	@Column
	@PrimaryKey
	@AutoIncrement
	private Long id;

	@Column
	@ForeignKey(table = SubjectTable.class, onDelete = OnAction.CASCADE, onUpdate = OnAction.CASCADE)
	@Unique(ExamData.UQ_EXAM)
	private Long subjectId;

	@Column
	@Unique(ExamData.UQ_EXAM)
	private int year;

	@Column
	@Unique(ExamData.UQ_EXAM)
	private ExamSeason season;

	@Column
	@Unique(ExamData.UQ_EXAM)
	private ExamType subtype;

	public ExamData(final Long id) {
		this.id = id;
	}

	public ExamData(final Long subjectId, final int year, final ExamSeason season, final ExamType subtype) {
		this.subjectId = subjectId;
		this.year = year;
		this.season = season;
		this.subtype = subtype;
	}

	@Override
	public ExamData clone() {
		return PCUtils.safeClone(super::clone);
	}

}
