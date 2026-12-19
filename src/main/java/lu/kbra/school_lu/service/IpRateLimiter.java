package lu.kbra.school_lu.service;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import lu.kbra.school_lu.config.RateLimitProperties;
import lu.kbra.school_lu.config.RateLimitProperties.Limits;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Service
public class IpRateLimiter {

	public enum Action {
		REQUEST,
		TEMPORARY_CREATION,
		REGISTRATION,
		REPORT,
		LINK
	}

	private record Key(String ip, Action action) {
	}

	private static final int[] SECONDS = { 600, 3600, 86400, 604800 };
	private static final int MAX_KEYS = 100_000;
	private final Map<Key, Counters> entries = new HashMap<>();
	private final Map<Action, Limits> limits;
	private final Clock clock;

	public IpRateLimiter(final RateLimitProperties properties, final Clock clock) {
		this.clock = clock;
		this.limits = Map.of(Action.REQUEST,
				properties.requests(),
				Action.TEMPORARY_CREATION,
				properties.temporaryCreation(),
				Action.REGISTRATION,
				properties.registration(),
				Action.REPORT,
				properties.reports(),
				Action.LINK,
				properties.linking());
	}

	public void check(final HttpServletRequest request, final HttpServletResponse response, final Action action) {
		final long wait = this.retryAfter(request.getRemoteAddr(), action);
		if (wait > 0) {
			response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
			throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
		}
	}

	// Zero admits the request. Otherwise wait until all exhausted windows have reset.
	public synchronized long retryAfter(final String ip, final Action action) {
		final long now = this.clock.instant().getEpochSecond();
		final Key key = new Key(ip, action);
		Counters counters = this.entries.get(key);
		if (counters == null) {
			if (this.entries.size() >= IpRateLimiter.MAX_KEYS) {
				return 60;
			}
			counters = new Counters();
			this.entries.put(key, counters);
		}
		return counters.acquire(now, this.limits.get(action));
	}

	@Scheduled(fixedRate = 60000)
	synchronized void evictExpired() {
		final long now = this.clock.instant().getEpochSecond();
		this.entries.values().removeIf(counters -> counters.resetAt[3] <= now);
	}

	private static class Counters {
		final long[] resetAt = new long[4];
		final int[] counts = new int[4];

		long acquire(final long now, final Limits limits) {
			final int[] maximum = { limits.per10Min(), limits.perHour(), limits.perDay(), limits.perWeek() };
			long wait = 0;
			for (int i = 0; i < IpRateLimiter.SECONDS.length; i++) {
				if (now >= this.resetAt[i]) {
					// Unix epoch was Thursday. Align weeks to Monday 00:00 UTC.
					final long offset = i == 3 ? 3 * 86400 : 0;
					this.resetAt[i] = now + IpRateLimiter.SECONDS[i] - (now + offset) % IpRateLimiter.SECONDS[i];
					this.counts[i] = 0;
				}
				if (this.counts[i] >= maximum[i]) {
					wait = Math.max(wait, this.resetAt[i] - now);
				}
			}
			if (wait == 0) {
				for (int i = 0; i < this.counts.length; i++) {
					this.counts[i]++;
				}
			}
			return wait;
		}
	}
}
