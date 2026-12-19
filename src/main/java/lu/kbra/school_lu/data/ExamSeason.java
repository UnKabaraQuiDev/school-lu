package lu.kbra.school_lu.data;

public enum ExamSeason {

	SUMMER,
	SEPTEMBER,
	EXERCICES,
	JANUARY;

	public static ExamSeason fromCsv(final String value) {
		return switch (value) {
		case "JANUARY" -> JANUARY;
		case "ETE", "SUMMER" -> SUMMER;
		case "SEPT", "SEPTEMBER" -> SEPTEMBER;
		case "EXERCICES" -> EXERCICES;
		default -> null;
		};
	}

}
