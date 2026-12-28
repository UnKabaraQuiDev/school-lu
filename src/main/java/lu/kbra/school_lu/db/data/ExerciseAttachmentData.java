package lu.kbra.school_lu.db.data;

import java.awt.geom.Rectangle2D;

import lu.kbra.pclib.PCUtils;
import lu.kbra.pclib.db.annotations.entry.AutoIncrement;
import lu.kbra.pclib.db.annotations.entry.Column;
import lu.kbra.pclib.db.annotations.entry.DefaultValue;
import lu.kbra.pclib.db.annotations.entry.ForeignKey;
import lu.kbra.pclib.db.annotations.entry.Nullable;
import lu.kbra.pclib.db.annotations.entry.PrimaryKey;
import lu.kbra.pclib.db.annotations.entry.Unique;
import lu.kbra.pclib.db.annotations.entry.def.MaxLength;
import lu.kbra.pclib.db.annotations.entry.def.TypeOverride;
import lu.kbra.pclib.db.domain.table.ForeignKeyData.OnAction;
import lu.kbra.pclib.db.impl.DatabaseEntry;
import lu.kbra.school_lu.data.ExamAttachmentType;
import lu.kbra.school_lu.data.TextPart;
import lu.kbra.school_lu.db.table.ExamAttachmentTable;
import lu.kbra.school_lu.db.table.ExerciseTable;
import lu.kbra.school_lu.db.type.ArrayColumnType;

import jakarta.validation.constraints.PositiveOrZero;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ExerciseAttachmentData implements DatabaseEntry {

	private static final int UQ_EXERCISE = 1;
	private static final int UQ_LOCATION = 2;

	@Column
	@PrimaryKey
	@AutoIncrement
	private Long id;

	@Column
	@Unique(ExerciseAttachmentData.UQ_EXERCISE)
	@ForeignKey(table = ExerciseTable.class, onDelete = OnAction.CASCADE, onUpdate = OnAction.CASCADE)
	private Long exerciseId;

	@Column
	@Unique(ExerciseAttachmentData.UQ_EXERCISE)
	@MaxLength(16)
	private ExamAttachmentType qualifier;

	@Column
	@Unique(ExerciseAttachmentData.UQ_EXERCISE)
	@PositiveOrZero
	@DefaultValue("0")
	private Integer alternativeIndex;

	@Column
	@Unique(ExerciseAttachmentData.UQ_LOCATION)
	private String location;

	@Column
	@ForeignKey(table = ExamAttachmentTable.class, onDelete = OnAction.CASCADE, onUpdate = OnAction.CASCADE)
	private Long examAttachmentId;

	@Column
	@Nullable
	private Rectangle2D.Float additiveRectangle;

	@Column
	@Nullable
	private Rectangle2D.Float[] subtractiveRectangles;

	@Column
	@Nullable
	@TypeOverride(ArrayColumnType.class)
	private TextPart[] texts;

	public ExerciseAttachmentData(final Long id) {
		this.id = id;
	}

	public ExerciseAttachmentData(final String location) {
		this.location = location;
	}

	public ExerciseAttachmentData(final Long exerciseId, final ExamAttachmentType qualifier, final Integer alternativeIndex) {
		this.exerciseId = exerciseId;
		this.qualifier = qualifier;
		this.alternativeIndex = alternativeIndex;
	}

	public ExerciseAttachmentData(
			final Long exerciseId,
			final ExamAttachmentType qualifier,
			final Integer alternativeIndex,
			final String location) {
		this.exerciseId = exerciseId;
		this.qualifier = qualifier;
		this.alternativeIndex = alternativeIndex;
		this.location = location;
	}

	public ExerciseAttachmentData(
			final Long exerciseId,
			final ExamAttachmentType qualifier,
			final Integer alternativeIndex,
			final String location,
			final Long examAttachmentId,
			final Rectangle2D.Float additiveRectangle,
			final Rectangle2D.Float[] subtractiveRectangles,
			final TextPart[] texts) {
		this.exerciseId = exerciseId;
		this.qualifier = qualifier;
		this.alternativeIndex = alternativeIndex;
		this.location = location;
		this.examAttachmentId = examAttachmentId;
		this.additiveRectangle = additiveRectangle;
		this.subtractiveRectangles = subtractiveRectangles;
		this.texts = texts;
	}

	@Override
	public ExerciseAttachmentData clone() {
		return PCUtils.safeClone(super::clone);
	}

}
