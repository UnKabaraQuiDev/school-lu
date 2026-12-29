package lu.kbra.school_lu.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import lu.kbra.pclib.db.exception.DBException;
import lu.kbra.pclib.db.exception.VersionConflictException;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.db.table.UserTable;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class TemporaryAccountService {

	public static final String COOKIE = "training-account";
	public static final Duration LIFETIME = Duration.ofDays(30);
	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
	private static final Pattern TOKEN = Pattern.compile("([1-9][0-9]{0,17})\\.([a-f0-9-]{36})");
	private final SecureRandom random = new SecureRandom();
	private final UserTable users;
	private final Clock clock;

	private final AuditService audit;

	public UserData create() {
		for (int attempt = 0; attempt < 10; attempt++) {
			final StringBuilder code = new StringBuilder();
			for (int i = 0; i < 5; i++) {
				code.append(TemporaryAccountService.ALPHABET.charAt(this.random.nextInt(TemporaryAccountService.ALPHABET.length())));
			}
			final UserData user = new UserData(code.toString(),
					code + UserData.TEMPORARY_DOMAIN,
					UserData.TEMPORARY_PREFIX + UUID.randomUUID());
			user.setEnabled(false);
			user.setLastLogin(this.clock.instant());
			try {
				final UserData saved = this.users.insertAndReload(user);
				audit.record(lu.kbra.school_lu.data.LogType.ACCOUNT_CREATED,
						"Temporary session created",
						"userId=" + saved.getId(),
						saved.getId());
				return saved;
			} catch (final DBException e) {
				// Only a unique violation can be resolved by generating another code.
				if (!(e.getCause() instanceof final SQLException sql) || !"23505".equals(sql.getSQLState())) {
					throw e;
				}
			}
		}
		throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
	}

	public UserData link(final String code) {
		final UserData user = this.users.byUsername(code)
				.flatMap(this::active)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
		audit.record(lu.kbra.school_lu.data.LogType.ACCOUNT_LINKED, "Temporary session linked", "userId=" + user.getId(), user.getId());
		return user;
	}

	public String token(final UserData user) {
		return user.getId() + "." + user.getPasswordHash().substring(UserData.TEMPORARY_PREFIX.length());
	}

	public Optional<UserData> resume(final String value) {
		final var matcher = TemporaryAccountService.TOKEN.matcher(value);
		if (!matcher.matches()) {
			return Optional.empty();
		}
		return this.users.loadIfExists(new UserData(Long.parseLong(matcher.group(1))))
				.filter(UserData::isFake)
				.filter(candidate -> !candidate.isSuspended())
				.filter(user -> MessageDigest.isEqual(value.getBytes(StandardCharsets.US_ASCII),
						this.token(user).getBytes(StandardCharsets.US_ASCII)))
				.flatMap(this::active);
	}

	private Optional<UserData> active(final UserData user) {
		final Instant now = this.clock.instant();
		final Instant last = user.getLastLogin();
		if (!user.isFake() || user.isSuspended() || last == null || !last.plus(TemporaryAccountService.LIFETIME).isAfter(now)) {
			return Optional.empty();
		}
		if (!last.isBefore(now.truncatedTo(ChronoUnit.DAYS))) {
			return Optional.of(user);
		}
		user.setLastLogin(now);
		try {
			return Optional.of(this.users.updateAndReload(user));
		} catch (final VersionConflictException e) {
			// A second device may already have renewed this account.
			return this.users.loadIfExists(new UserData(user.getId()))
					.filter(UserData::isFake)
					.filter(candidate -> !candidate.isSuspended())
					.filter(updated -> updated.getLastLogin().isAfter(now.minus(TemporaryAccountService.LIFETIME)));
		}
	}

	@Scheduled(cron = "${app.training.cleanup-cron:0 0 3 * * *}", zone = "UTC")
	public void deleteExpired() {
		this.users.inactiveSince(this.clock.instant().minus(TemporaryAccountService.LIFETIME))
				.stream()
				.filter(UserData::isFake)
				.forEach(user -> {
					this.users.deleteIfExists(user);
					audit.record(lu.kbra.school_lu.data.LogType.ACCOUNT_EXPIRED,
							"Temporary session expired",
							"userId=" + user.getId(),
							user.getId());
				});
	}
}
