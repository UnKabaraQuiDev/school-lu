package lu.kbra.school_lu.data;

import com.fasterxml.jackson.annotation.JsonValue;

public enum ExamSeason {

	SUMMER,
	SEPTEMBER,
	EXERCICES,
	// Retained to read existing database rows. API responses and new imports use SUMMER.
	JANUARY;

	@JsonValue
	public String jsonValue() {
		return this == JANUARY ? SUMMER.name() : this.name();
	}

	public static ExamSeason fromCsv(final String value) {
		return switch (value) {
		case "JANUARY", "ETE", "SUMMER" -> SUMMER;
		case "SEPT", "SEPTEMBER" -> SEPTEMBER;
		case "EXERCICES" -> EXERCICES;
		default -> null;
		};
	}

}
