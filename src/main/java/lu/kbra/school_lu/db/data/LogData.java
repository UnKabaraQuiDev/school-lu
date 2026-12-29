package lu.kbra.school_lu.db.data;

import java.time.Instant;

import lu.kbra.pclib.db.annotations.entry.*;
import lu.kbra.pclib.db.annotations.entry.def.MaxLength;
import lu.kbra.pclib.db.impl.DatabaseEntry;
import lu.kbra.school_lu.data.LogType;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class LogData implements DatabaseEntry {
	@Column
	@PrimaryKey
	@AutoIncrement
	private Long id;
	@Column
	@DefaultValue("{F:current_timestamp}")
	private Instant timestamp;
	@Column
	@MaxLength(40)
	private LogType type;
	@Column
	@MaxLength(240)
	private String title;
	@Column
	private String details;
	@Column
	@MaxLength(200)
	private String actor;
	@Column
	@Nullable
	@Index
	private Long targetUserId;
}
