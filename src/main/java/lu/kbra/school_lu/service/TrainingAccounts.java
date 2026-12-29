package lu.kbra.school_lu.service;

import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.WebUtils;

import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.service.IpRateLimiter.Action;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class TrainingAccounts implements HandlerInterceptor {

	private static final String ATTRIBUTE = TrainingAccounts.class.getName();
	private final TemporaryAccountService accounts;
	private final IpRateLimiter limiter;

	@Override
	public boolean preHandle(final HttpServletRequest request, final HttpServletResponse response, final Object handler) {
		this.resume(request).ifPresent(user -> this.attach(request, response, user));
		return true;
	}

	public Optional<UserData> resume(final HttpServletRequest request) {
		final Cookie cookie = WebUtils.getCookie(request, TemporaryAccountService.COOKIE);
		return cookie != null && request.getUserPrincipal() == null ? this.accounts.resume(cookie.getValue()) : Optional.empty();
	}

	public void clear(final HttpServletRequest request, final HttpServletResponse response) {
		request.removeAttribute(TrainingAccounts.ATTRIBUTE);
		if (WebUtils.getCookie(request, TemporaryAccountService.COOKIE) != null) {
			this.setCookie(request, response, "", 0);
		}
	}

	public UserData current(final HttpServletRequest request, final HttpServletResponse response, final boolean create) {
		final UserData user = (UserData) request.getAttribute(TrainingAccounts.ATTRIBUTE);
		if (user != null) {
			return user;
		}
		if (!create) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
		}
		this.limiter.check(request, response, Action.TEMPORARY_CREATION);
		return this.attach(request, response, this.accounts.create());
	}

	public UserData link(final HttpServletRequest request, final HttpServletResponse response, final String code) {
		if (request.getUserPrincipal() != null) {
			throw new ResponseStatusException(HttpStatus.CONFLICT);
		}
		this.limiter.check(request, response, Action.LINK);
		return this.attach(request, response, this.accounts.link(code));
	}

	private UserData attach(final HttpServletRequest request, final HttpServletResponse response, final UserData user) {
		request.setAttribute(TrainingAccounts.ATTRIBUTE, user);
		this.limiter.identify(request, user);
		this.setCookie(request, response, this.accounts.token(user), (int) TemporaryAccountService.LIFETIME.toSeconds());
		return user;
	}

	private void setCookie(final HttpServletRequest request, final HttpServletResponse response, final String token, final int maxAge) {
		final Cookie cookie = new Cookie(TemporaryAccountService.COOKIE, token);
		cookie.setHttpOnly(true);
		cookie.setSecure(request.isSecure());
		cookie.setAttribute("SameSite", "Lax");
		cookie.setPath("/");
		cookie.setMaxAge(maxAge);
		response.addCookie(cookie);
	}
}
