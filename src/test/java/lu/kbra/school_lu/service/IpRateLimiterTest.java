package lu.kbra.school_lu.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import lu.kbra.school_lu.config.RateLimitProperties;
import lu.kbra.school_lu.config.RateLimitProperties.Limits;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.service.IpRateLimiter.Action;
import lu.kbra.school_lu.service.IpRateLimiter.Window;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class IpRateLimiterTest {

	private final Clock clock = mock(Clock.class);
	private final Instant monday = Instant.parse("2026-12-14T00:00:00Z");
	private final Limits limits = new Limits(1, 2, 3, 4);
	private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
	private final IpRateLimiter limiter = new IpRateLimiter(new RateLimitProperties(limits, limits, limits, limits, limits),
			clock,
			registry);

	private long acquire(long seconds) {
		when(clock.instant()).thenReturn(monday.plusSeconds(seconds));
		return limiter.retryAfter("client", Action.REQUEST);
	}

	@Test
	void respectsAllFourWindowsAndLongestRetryTime() {
		assertEquals(0, acquire(0));
		assertEquals(599, acquire(1));
		assertEquals(0, acquire(600));
		assertEquals(2999, acquire(601));
		assertEquals(0, acquire(3600));
		assertEquals(82799, acquire(3601));
		assertEquals(0, acquire(86400));
		assertEquals(518399, acquire(86401));
		assertEquals(0, acquire(604800));
	}

	@Test
	void concurrentRequestsShareOneAllowanceButIpsAndActionsAreIndependent() {
		when(clock.instant()).thenReturn(monday);
		for (Action action : Action.values()) {
			long admitted = IntStream.range(0, 20).parallel().filter(i -> limiter.retryAfter("client", action) == 0).count();
			assertEquals(1, admitted);
			assertEquals(0, limiter.retryAfter("other", action));
		}
	}

	@Test
	void snapshotIsReadOnlyAndReflectsQuietWindowResetsAndExpiry() {
		assertEquals(0, acquire(0));
		var first = limiter.snapshot(Action.REQUEST, Window.TEN_MINUTES, "client", "", 12).getFirst();
		assertEquals(1, first.current());
		assertEquals(1, first.threshold());
		assertTrue(first.exhausted());
		assertEquals(600, first.retryAfter());
		assertEquals(1, limiter.snapshot(Action.REQUEST, Window.TEN_MINUTES, "client", "", 12).getFirst().current());
		when(clock.instant()).thenReturn(monday.plusSeconds(600));
		var reset = limiter.snapshot(Action.REQUEST, Window.TEN_MINUTES, "client", "", 12).getFirst();
		assertEquals(0, reset.current());
		assertEquals(0, reset.rejected());
		assertFalse(reset.exhausted());
		assertEquals(0, reset.retryAfter());
		assertEquals(0, acquire(600));
		when(clock.instant()).thenReturn(monday.plusSeconds(604800));
		assertTrue(limiter.snapshot(Action.REQUEST, Window.WEEK, "", "", 12).isEmpty());
		limiter.evictExpired();
		assertTrue(limiter.snapshot(Action.REQUEST, Window.TEN_MINUTES, "", "", 12).isEmpty());
	}

	@Test
	void reportsEveryExhaustedWindowWithoutIncrementingAdmittedCounts() {
		acquire(0);
		acquire(1);
		acquire(600);
		acquire(601);
		var ten = limiter.snapshot(Action.REQUEST, Window.TEN_MINUTES, "client", "", 12).getFirst();
		var hour = limiter.snapshot(Action.REQUEST, Window.HOUR, "client", "", 12).getFirst();
		assertEquals(1, ten.current());
		assertEquals(1, ten.rejected());
		assertEquals(2, hour.current());
		assertEquals(1, hour.rejected());
		assertEquals(2999, ten.retryAfter());
		assertEquals(2, registry.get("school.rate.limit.rejections").tags("action", "REQUEST", "window", "10m").counter().count());
		assertEquals(1, registry.get("school.rate.limit.rejections").tags("action", "REQUEST", "window", "1h").counter().count());
		assertEquals(0, registry.get("school.rate.limit.rejections").tags("action", "REQUEST", "window", "1d").counter().count());
		// Only bounded action/window labels are exported to Prometheus.
		assertTrue(registry.getMeters()
				.stream()
				.allMatch(m -> m.getId().getTags().stream().noneMatch(t -> t.getKey().equals("ip") || t.getKey().equals("user"))));
	}

	@Test
	void attributesVerifiedIdentitiesWhileKeepingOneSharedIpAllowance() {
		when(clock.instant()).thenReturn(monday);
		var request = new MockHttpServletRequest();
		request.setRemoteAddr("203.0.113.1");
		SecurityContextHolder.getContext()
				.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("alice", "unused", java.util.List.of()));
		try {
			assertEquals(0, limiter.retryAfter(request, Action.REQUEST));
		} finally {
			SecurityContextHolder.clearContext();
		}
		assertEquals("user:alice", limiter.snapshot(Action.REQUEST, Window.TEN_MINUTES, "203.0.113", "ALICE", 12).getFirst().user());
		UserData temporary = new UserData("TMP01", "TMP01@school-lu.kbra.lu", "!temporary:locked");
		temporary.setEnabled(false);
		temporary.setId(42L);
		limiter.identify(request, temporary);
		assertEquals(600, limiter.retryAfter(request, Action.REQUEST));
		var result = limiter.snapshot(Action.REQUEST, Window.TEN_MINUTES, "", "temporary:42", 12).getFirst();
		assertEquals(1, result.current());
		assertEquals("temporary:42", result.user());
		assertFalse(result.toString().contains("!temporary:"));
		assertFalse(result.toString().contains("TMP01"));
		assertTrue(limiter.snapshot(Action.REQUEST, Window.TEN_MINUTES, "other", "", 12).isEmpty());
		assertThrows(org.springframework.web.server.ResponseStatusException.class,
				() -> limiter.snapshot(Action.REQUEST, Window.HOUR, "", "", 101));
		assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> Window.fromLabel("bogus"));
	}
}
