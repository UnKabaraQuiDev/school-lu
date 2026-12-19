package lu.kbra.school_lu.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

@Validated
@ConfigurationProperties("app.security.rate-limit")
public record RateLimitProperties(
		@NotNull @Valid Limits requests,
		@NotNull @Valid Limits temporaryCreation,
		@NotNull @Valid Limits registration,
		@NotNull @Valid Limits reports,
		@NotNull @Valid Limits linking) {

	public record Limits(@Positive int per10Min, @Positive int perHour, @Positive int perDay, @Positive int perWeek) {
	}
}
