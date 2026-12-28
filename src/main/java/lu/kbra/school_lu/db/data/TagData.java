package lu.kbra.school_lu.db.data;

import lu.kbra.pclib.PCUtils;
import lu.kbra.pclib.db.annotations.entry.AutoIncrement;
import lu.kbra.pclib.db.annotations.entry.Column;
import lu.kbra.pclib.db.annotations.entry.PrimaryKey;
import lu.kbra.pclib.db.annotations.entry.Unique;
import lu.kbra.pclib.db.annotations.entry.def.MaxLength;
import lu.kbra.pclib.db.impl.DatabaseEntry;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class TagData implements DatabaseEntry {

	private static final int UQ_TAG = 1;

	@Column
	@PrimaryKey
	@AutoIncrement
	private Long id;

	@Column
	@Unique(TagData.UQ_TAG)
	@MaxLength(100)
	private String name;

	@Column
	private int color;

	public TagData(final Long id) {
		this.id = id;
	}

	public TagData(final String name) {
		this.name = name;
	}

	@Override
	public TagData clone() {
		return PCUtils.safeClone(super::clone);
	}

}
