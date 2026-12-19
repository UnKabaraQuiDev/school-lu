package lu.kbra.school_lu.db.data;

import lu.kbra.pclib.db.annotations.entry.AutoIncrement;
import lu.kbra.pclib.db.annotations.entry.Column;
import lu.kbra.pclib.db.annotations.entry.ForeignKey;
import lu.kbra.pclib.db.annotations.entry.Nullable;
import lu.kbra.pclib.db.annotations.entry.PrimaryKey;
import lu.kbra.pclib.db.annotations.entry.Unique;
import lu.kbra.pclib.db.annotations.entry.def.MaxLength;
import lu.kbra.pclib.db.domain.table.ForeignKeyData.OnAction;
import lu.kbra.pclib.db.impl.DatabaseEntry;
import lu.kbra.school_lu.db.table.ExamPartTable;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ExerciseData implements DatabaseEntry {

	@Column
	@PrimaryKey
	@AutoIncrement
	private Long id;

	@Column
	@Unique
	@ForeignKey(table = ExamPartTable.class, onDelete = OnAction.CASCADE, onUpdate = OnAction.CASCADE)
	private Long examPartId;

	@Column
	@Unique
	private int exerciseIndex;

	@Column
	@Nullable
	@MaxLength(64)
	private String name;

	public ExerciseData(final Long id) {
		this.id = id;
	}

	public ExerciseData(final Long examPartId, final int exerciseIndex) {
		this.examPartId = examPartId;
		this.exerciseIndex = exerciseIndex;
	}

	public ExerciseData(final Long examPartId, final int exerciseIndex, final String name) {
		this.examPartId = examPartId;
		this.exerciseIndex = exerciseIndex;
		this.name = name;
	}

}
