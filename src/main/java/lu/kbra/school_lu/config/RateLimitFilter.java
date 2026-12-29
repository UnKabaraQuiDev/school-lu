package lu.kbra.school_lu.config;

import java.io.IOException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.filter.OncePerRequestFilter;

import lu.kbra.school_lu.service.IpRateLimiter;
import lu.kbra.school_lu.service.IpRateLimiter.Action;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
class RateLimitFilter extends OncePerRequestFilter {

	private final IpRateLimiter limiter;
	private final CorsConfigurationSource cors;
	private final DefaultCorsProcessor corsProcessor = new DefaultCorsProcessor();

	@Override
	protected void doFilterInternal(final HttpServletRequest request, final HttpServletResponse response, final FilterChain chain)
			throws ServletException,
				IOException {
		final long wait = this.limiter.retryAfter(request, Action.REQUEST);
		if (wait > 0) {
			// This filter runs before CorsFilter so even preflight requests are counted.
			response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
			response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
			this.corsProcessor.processRequest(this.cors.getCorsConfiguration(request), request, response);
			return;
		}
		try {
			chain.doFilter(request, response);
		} finally {
			this.limiter.observeIdentity(request);
		}
	}
}
