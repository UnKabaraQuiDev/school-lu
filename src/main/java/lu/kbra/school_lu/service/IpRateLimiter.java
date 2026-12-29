package lu.kbra.school_lu.service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import lu.kbra.school_lu.config.RateLimitProperties;
import lu.kbra.school_lu.config.RateLimitProperties.Limits;
import lu.kbra.school_lu.db.data.UserData;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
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

	public enum Window {
		TEN_MINUTES("10m", 600),
		HOUR("1h", 3600),
		DAY("1d", 86400),
		WEEK("1w", 604800);

		private final String label;
		private final int seconds;

		Window(String label, int seconds) {
			this.label = label;
			this.seconds = seconds;
		}

		public static Window fromLabel(String label) {
			for (var window : values())
				if (window.label.equals(label))
					return window;
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid rate-limit window");
		}
	}

	public record Snapshot(
			String ip,
			String user,
			String client,
			String action,
			String window,
			long current,
			long threshold,
			long rejected,
			boolean exhausted,
			long resetAfter,
			long retryAfter) {
	}

	private record Key(String ip, Action action) {
	}

	private static final String IDENTITY_ATTRIBUTE = IpRateLimiter.class.getName() + ".identity";
	private static final Window[] WINDOWS = Window.values();
	private static final int MAX_KEYS = 100_000;
	private final Map<Key, Counters> entries = new HashMap<>();
	private final Map<Action, Limits> limits;
	private final Clock clock;
	private final Map<Action, Counter[]> rejections = new EnumMap<>(Action.class);
	private final Map<Action, Counter> capacityRejections = new EnumMap<>(Action.class);

	public IpRateLimiter(final RateLimitProperties properties, final Clock clock, final MeterRegistry registry) {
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
		for (var action : Action.values()) {
			var counters = new Counter[WINDOWS.length];
			for (var window : WINDOWS)
				counters[window.ordinal()] = Counter.builder("school.rate.limit.rejections")
						.description("Rejected requests per exhausted limit window; one request can exhaust multiple windows")
						.tag("action", action.name())
						.tag("window", window.label)
						.register(registry);
			this.rejections.put(action, counters);
			this.capacityRejections.put(action,
					Counter.builder("school.rate.limit.capacity.rejections")
							.description("Requests rejected because the IP tracker is full")
							.tag("action", action.name())
							.register(registry));
		}
	}

	public void check(final HttpServletRequest request, final HttpServletResponse response, final Action action) {
		final long wait = this.retryAfter(request, action);
		if (wait > 0) {
			response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
			throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
		}
	}

	public long retryAfter(HttpServletRequest request, Action action) {
		return this.acquire(request.getRemoteAddr(), action, identity(request));
	}

	private static String identity(HttpServletRequest request) {
		if (request.getAttribute(IDENTITY_ATTRIBUTE) instanceof String value)
			return value;
		var auth = SecurityContextHolder.getContext().getAuthentication();
		return auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken) ? "user:" + auth.getName() : null;
	}

	// This is attribution of an IP's shared allowance, never a separate user allowance.
	public void identify(HttpServletRequest request, UserData user) {
		request.setAttribute(IDENTITY_ATTRIBUTE, user.isFake() ? "temporary:" + user.getId() : "user:" + user.getUsername());
		this.observeIdentity(request);
	}

	public synchronized void observeIdentity(HttpServletRequest request) {
		String identity = identity(request);
		if (identity == null)
			return;
		for (var action : Action.values()) {
			var counters = this.entries.get(new Key(request.getRemoteAddr(), action));
			if (counters != null)
				counters.user = identity;
		}
	}

	// Zero admits the request. Otherwise wait until all exhausted windows have reset.
	public long retryAfter(final String ip, final Action action) {
		return this.acquire(ip, action, null);
	}

	private synchronized long acquire(String ip, Action action, String user) {
		final long now = this.clock.instant().getEpochSecond();
		final Key key = new Key(ip, action);
		Counters counters = this.entries.get(key);
		if (counters == null) {
			if (this.entries.size() >= IpRateLimiter.MAX_KEYS) {
				this.capacityRejections.get(action).increment();
				return 60;
			}
			counters = new Counters();
			this.entries.put(key, counters);
		}
		if (user != null)
			counters.user = user;
		return counters.acquire(now, maximum(this.limits.get(action)), this.rejections.get(action));
	}

	public synchronized List<Snapshot> snapshot(Action action, Window window, String ip, String user, int limit) {
		if (ip.length() > 128 || user.length() > 320 || limit < 1 || limit > 100)
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
		long now = this.clock.instant().getEpochSecond();
		int index = window.ordinal();
		int[] maximum = maximum(this.limits.get(action));
		String userQuery = user.toLowerCase(Locale.ROOT);
		var result = new ArrayList<Snapshot>();
		for (var entry : this.entries.entrySet()) {
			var key = entry.getKey();
			var counters = entry.getValue();
			if (key.action != action || !key.ip.contains(ip) || !counters.user.toLowerCase(Locale.ROOT).contains(userQuery)
					|| counters.resetAt[3] <= now)
				continue;
			long current = counters.resetAt[index] > now ? counters.counts[index] : 0;
			long rejected = counters.resetAt[index] > now ? counters.rejected[index] : 0;
			result.add(new Snapshot(key.ip,
					counters.user,
					key.ip + " | " + counters.user,
					action.name(),
					window.label,
					current,
					maximum[index],
					rejected,
					current >= maximum[index],
					Math.max(0, counters.resetAt[index] - now),
					counters.waitForReset(now, maximum)));
		}
		return result.stream()
				.sorted(Comparator.comparingLong(Snapshot::current)
						.reversed()
						.thenComparing(Comparator.comparingLong(Snapshot::rejected).reversed())
						.thenComparing(Snapshot::ip))
				.limit(limit)
				.toList();
	}

	private static int[] maximum(Limits limits) {
		return new int[] { limits.per10Min(), limits.perHour(), limits.perDay(), limits.perWeek() };
	}

	@Scheduled(fixedRate = 60000)
	synchronized void evictExpired() {
		final long now = this.clock.instant().getEpochSecond();
		this.entries.values().removeIf(counters -> counters.resetAt[3] <= now);
	}

	private static class Counters {
		final long[] resetAt = new long[4];
		final int[] counts = new int[4];
		final long[] rejected = new long[4];
		String user = "unidentified";

		long acquire(final long now, final int[] maximum, final Counter[] metrics) {
			long wait = 0;
			for (int i = 0; i < WINDOWS.length; i++) {
				if (now >= this.resetAt[i]) {
					// Unix epoch was Thursday. Align weeks to Monday 00:00 UTC.
					final long offset = i == 3 ? 3 * 86400 : 0;
					int seconds = WINDOWS[i].seconds;
					this.resetAt[i] = now + seconds - (now + offset) % seconds;
					this.counts[i] = 0;
					this.rejected[i] = 0;
				}
				if (this.counts[i] >= maximum[i]) {
					wait = Math.max(wait, this.resetAt[i] - now);
					this.rejected[i]++;
					metrics[i].increment();
				}
			}
			if (wait == 0) {
				for (int i = 0; i < this.counts.length; i++) {
					this.counts[i]++;
				}
			}
			return wait;
		}

		long waitForReset(long now, int[] maximum) {
			long wait = 0;
			for (int i = 0; i < maximum.length; i++)
				if (resetAt[i] > now && counts[i] >= maximum[i])
					wait = Math.max(wait, resetAt[i] - now);
			return wait;
		}
	}
}
