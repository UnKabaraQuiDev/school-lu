package lu.kbra.school_lu.db.data;

import java.time.Instant;

import lu.kbra.pclib.db.annotations.entry.AutoIncrement;
import lu.kbra.pclib.db.annotations.entry.Column;
import lu.kbra.pclib.db.annotations.entry.PrimaryKey;
import lu.kbra.pclib.db.annotations.entry.def.MaxLength;
import lu.kbra.pclib.db.impl.DatabaseEntry;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class IssueData implements DatabaseEntry {
	public enum Kind {
		CROP,
		ASSOCIATION,
		CONTENT,
		OTHER
	}

	public enum Status {
		SUBMITTED,
		INVALID,
		RESOLVED
	}

	@Column
	@PrimaryKey
	@AutoIncrement
	private Long id;
	@Column
	@MaxLength(300)
	private String reference;
	@Column
	@MaxLength(16)
	private Kind kind;
	@Column
	@MaxLength(240)
	private String message;
	@Column
	@MaxLength(700)
	private String comment;
	@Column
	@MaxLength(16)
	private Status status;
	@Column
	private Instant submittedAt;
	@Column
	private boolean notified;
}
