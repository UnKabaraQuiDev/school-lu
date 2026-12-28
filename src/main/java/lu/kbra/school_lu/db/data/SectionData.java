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
public class SectionData implements DatabaseEntry {

	private static final int UQ_SECTION = 1;

	@Column
	@PrimaryKey
	@AutoIncrement
	private Long id;

	@Column
	@Unique(SectionData.UQ_SECTION)
	@MaxLength(10)
	private String name;

	public SectionData(final Long id) {
		this.id = id;
	}

	public SectionData(final String name) {
		this.name = name;
	}

	@Override
	public SectionData clone() {
		return PCUtils.safeClone(super::clone);
	}

}
