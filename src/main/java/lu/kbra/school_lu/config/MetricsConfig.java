package lu.kbra.school_lu.config;

import java.util.Locale;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import lu.kbra.school_lu.data.ExerciseStatus;
import lu.kbra.school_lu.db.data.IssueData.Status;
import lu.kbra.school_lu.db.table.ExamTable;
import lu.kbra.school_lu.db.table.ExerciseTable;
import lu.kbra.school_lu.db.table.IssueTable;
import lu.kbra.school_lu.db.table.SectionTable;
import lu.kbra.school_lu.db.table.SubjectTable;
import lu.kbra.school_lu.db.table.TagTable;
import lu.kbra.school_lu.db.table.UserExerciseTable;
import lu.kbra.school_lu.db.table.UserTable;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;

@Configuration
public class MetricsConfig {

	@Bean
	MeterBinder schoolMetrics(
			final ExamTable exams,
			final ExerciseTable exercises,
			final UserTable users,
			final UserExerciseTable progress,
			final SubjectTable subjects,
			final SectionTable sections,
			final TagTable tags,
			final IssueTable issues) {
		return registry -> {
			Gauge.builder("school.exams", exams, ExamTable::count).register(registry);
			Gauge.builder("school.exercises", exercises, ExerciseTable::count).register(registry);
			Gauge.builder("school.users", users, UserTable::count).description("All stored accounts").register(registry);
			Gauge.builder("school.users.registered", users, UserTable::countRegistered).register(registry);
			Gauge.builder("school.users.temporary", users, UserTable::countTemporary).register(registry);
			Gauge.builder("school.exercises.done", progress, table -> table.countByStatus(ExerciseStatus.SUCCESS))
					.description("Successfully completed user-exercise records across all accounts")
					.register(registry);
			Gauge.builder("school.exercise.progress", progress, UserExerciseTable::count)
					.description("Stored exercise progress records across all accounts")
					.register(registry);
			for (final ExerciseStatus status : ExerciseStatus.values()) {
				Gauge.builder("school.exercise.progress.status", progress, table -> table.countByStatus(status))
						.tag("status", status.name().toLowerCase(Locale.ROOT))
						.register(registry);
			}
			Gauge.builder("school.subjects", subjects, SubjectTable::count).register(registry);
			Gauge.builder("school.sections", sections, SectionTable::count).register(registry);
			Gauge.builder("school.tags", tags, TagTable::count).register(registry);
			Gauge.builder("school.issues", issues, IssueTable::count).register(registry);
			for (final Status status : Status.values()) {
				Gauge.builder("school.issues.status", issues, table -> table.countByStatus(status))
						.tag("status", status.name().toLowerCase(Locale.ROOT))
						.register(registry);
			}
		};
	}
}
