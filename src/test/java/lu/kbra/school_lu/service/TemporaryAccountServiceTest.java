package lu.kbra.school_lu.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.db.table.UserTable;

class TemporaryAccountServiceTest {

	private final Instant now = Instant.parse("2026-12-15T12:00:00Z");
	private final UserTable users = mock(UserTable.class);
	private final TemporaryAccountService service = new TemporaryAccountService(users, Clock.fixed(now, ZoneOffset.UTC));

	private UserData account(Instant last) {
		UserData user = new UserData("ABC12", "ABC12@school-lu.kbra.lu", UserData.TEMPORARY_PREFIX + UUID.randomUUID());
		user.setEnabled(false);
		user.setId(42L);
		user.setLastLogin(last);
		return user;
	}

	@Test
	void retriesUniqueConflictAndUsesCodeForNameAndEmail() {
		when(users.insertTemporary(anyString(), anyString(), anyString(), eq(now))).thenReturn(Optional.empty()).thenAnswer(call -> {
			String code = call.getArgument(0);
			assertTrue(code.matches("[A-Z0-9]{5}"));
			assertEquals(code + "@school-lu.kbra.lu", call.getArgument(1));
			return Optional.of(account(now));
		});
		assertTrue(service.create().isFake());
		verify(users, times(2)).insertTemporary(anyString(), anyString(), anyString(), eq(now));
	}

	@Test
	void twoDevicesShareProgressAndOnlyRenewOncePerUtcDay() {
		Instant yesterday = now.minus(1, ChronoUnit.DAYS);
		UserData user = account(yesterday);
		UserData refreshed = user.clone();
		refreshed.setLastLogin(now);
		when(users.findById(42)).thenReturn(Optional.of(user));
		when(users.touchTemporary(now, 42, yesterday)).thenReturn(Optional.of(refreshed));
		when(users.byUsername("ABC12")).thenReturn(Optional.of(refreshed));

		assertSame(refreshed, service.resume(service.token(user)).orElseThrow());
		assertSame(refreshed, service.link("ABC12"));
		verify(users, times(1)).touchTemporary(any(), anyLong(), any());
	}

	@Test
	void rejectsWrongCookieExpiredAndRealAccountsBeforeRenewal() {
		UserData expired = account(now.minus(30, ChronoUnit.DAYS));
		when(users.findById(42)).thenReturn(Optional.of(account(now.minus(1, ChronoUnit.DAYS))), Optional.of(expired));
		assertTrue(service.resume(service.token(expired)).isEmpty());
		assertTrue(service.resume(service.token(expired)).isEmpty());
		when(users.byUsername("ABC12")).thenReturn(Optional.of(expired), Optional.of(new UserData("ABC12", "me@example.org", "hash")));
		assertThrows(ResponseStatusException.class, () -> service.link("ABC12"));
		assertThrows(ResponseStatusException.class, () -> service.link("ABC12"));
		verify(users, never()).touchTemporary(any(), anyLong(), any());
		service.deleteExpired();
		verify(users).deleteExpiredTemporary(expired.getLastLogin());
	}
}
