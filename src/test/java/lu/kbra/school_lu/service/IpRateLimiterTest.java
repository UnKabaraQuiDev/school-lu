package lu.kbra.school_lu.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import lu.kbra.school_lu.config.RateLimitProperties;
import lu.kbra.school_lu.config.RateLimitProperties.Limits;
import lu.kbra.school_lu.service.IpRateLimiter.Action;

class IpRateLimiterTest {

	private final Clock clock = mock(Clock.class);
	private final Instant monday = Instant.parse("2026-12-14T00:00:00Z");
	private final Limits limits = new Limits(1, 2, 3, 4);
	private final IpRateLimiter limiter = new IpRateLimiter(new RateLimitProperties(limits, limits, limits, limits, limits), clock);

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
}
