package lu.kbra.school_lu.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import lu.kbra.pclib.db.exception.DBException;
import lu.kbra.pclib.db.exception.VersionConflictException;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.db.table.UserTable;

class TemporaryAccountServiceTest {

	private final Instant now = Instant.parse("2026-12-15T12:00:00Z");
	private final UserTable users = mock(UserTable.class);
	private final TemporaryAccountService service = new TemporaryAccountService(users,
			Clock.fixed(now, ZoneOffset.UTC),
			mock(AuditService.class));

	private UserData account(Instant last) {
		UserData user = new UserData("ABC12", "ABC12@school-lu.kbra.lu", UserData.TEMPORARY_PREFIX + UUID.randomUUID());
		user.setEnabled(false);
		user.setId(42L);
		user.setLastLogin(last);
		return user;
	}

	@Test
	void retriesUniqueConflictAndUsesCodeForNameAndEmail() {
		DBException duplicate = new DBException(new SQLException("duplicate key", "23505"));
		UserData reloaded = account(now);
		when(users.insertAndReload(any(UserData.class))).thenThrow(duplicate).thenAnswer(call -> {
			UserData candidate = call.getArgument(0);
			assertTrue(candidate.getUsername().matches("[A-Z0-9]{5}"));
			assertEquals(candidate.getUsername() + "@school-lu.kbra.lu", candidate.getEmail());
			assertTrue(candidate.isFake());
			assertEquals(now, candidate.getLastLogin());
			return reloaded;
		});
		assertSame(reloaded, service.create());
		verify(users, times(2)).insertAndReload(any(UserData.class));
	}

	@Test
	void propagatesOtherDatabaseFailuresWithoutRetrying() {
		DBException failure = new DBException(new SQLException("connection failed", "08006"));
		when(users.insertAndReload(any(UserData.class))).thenThrow(failure);
		assertSame(failure, assertThrows(DBException.class, service::create));
		verify(users).insertAndReload(any(UserData.class));
	}

	@Test
	void reloadsAfterConcurrentRenewal() {
		UserData stale = account(now.minus(1, ChronoUnit.DAYS));
		UserData renewed = stale.clone();
		renewed.setLastLogin(now);
		when(users.byUsername("ABC12")).thenReturn(Optional.of(stale));
		when(users.updateAndReload(stale)).thenThrow(new VersionConflictException());
		when(users.loadIfExists(new UserData(42L))).thenReturn(Optional.of(renewed));
		assertSame(renewed, service.link("ABC12"));
	}

	@Test
	void twoDevicesShareProgressAndOnlyRenewOncePerUtcDay() {
		Instant yesterday = now.minus(1, ChronoUnit.DAYS);
		UserData user = account(yesterday);
		UserData refreshed = user.clone();
		refreshed.setLastLogin(now);
		when(users.loadIfExists(new UserData(42L))).thenReturn(Optional.of(user));
		when(users.updateAndReload(user)).thenReturn(refreshed);
		when(users.byUsername("ABC12")).thenReturn(Optional.of(refreshed));

		assertSame(refreshed, service.resume(service.token(user)).orElseThrow());
		assertSame(refreshed, service.link("ABC12"));
		assertEquals(now, user.getLastLogin());
		verify(users).updateAndReload(any(UserData.class));
	}

	@Test
	void rejectsWrongCookieExpiredAndRealAccountsBeforeRenewal() {
		UserData expired = account(now.minus(30, ChronoUnit.DAYS));
		when(users.loadIfExists(new UserData(42L))).thenReturn(Optional.of(account(now.minus(1, ChronoUnit.DAYS))), Optional.of(expired));
		assertTrue(service.resume(service.token(expired)).isEmpty());
		assertTrue(service.resume(service.token(expired)).isEmpty());
		when(users.byUsername("ABC12")).thenReturn(Optional.of(expired), Optional.of(new UserData("ABC12", "me@example.org", "hash")));
		assertThrows(ResponseStatusException.class, () -> service.link("ABC12"));
		assertThrows(ResponseStatusException.class, () -> service.link("ABC12"));
		verify(users, never()).updateAndReload(any(UserData.class));
	}

	@Test
	void cleanupDeletesOnlyExpiredTemporaryAccounts() {
		Instant cutoff = now.minus(30, ChronoUnit.DAYS);
		UserData expired = account(cutoff);
		UserData disabled = new UserData("REAL1", "REAL1@school-lu.kbra.lu", "password-hash");
		disabled.setEnabled(false);
		disabled.setLastLogin(cutoff);
		when(users.inactiveSince(cutoff)).thenReturn(List.of(expired, disabled));

		service.deleteExpired();

		verify(users).deleteIfExists(expired);
		verify(users, never()).deleteIfExists(disabled);
	}
}
