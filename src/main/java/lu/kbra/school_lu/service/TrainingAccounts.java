package lu.kbra.school_lu.service;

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
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		Cookie cookie = WebUtils.getCookie(request, TemporaryAccountService.COOKIE);
		if (cookie != null && request.getUserPrincipal() == null) {
			accounts.resume(cookie.getValue()).ifPresent(user -> attach(request, response, user));
		}
		return true;
	}

	public UserData current(HttpServletRequest request, HttpServletResponse response, boolean create) {
		UserData user = (UserData) request.getAttribute(ATTRIBUTE);
		if (user != null) {
			return user;
		}
		if (!create) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
		}
		limiter.check(request, response, Action.TEMPORARY_CREATION);
		return attach(request, response, accounts.create());
	}

	public UserData link(HttpServletRequest request, HttpServletResponse response, String code) {
		if (request.getUserPrincipal() != null) {
			throw new ResponseStatusException(HttpStatus.CONFLICT);
		}
		limiter.check(request, response, Action.LINK);
		return attach(request, response, accounts.link(code));
	}

	private UserData attach(HttpServletRequest request, HttpServletResponse response, UserData user) {
		request.setAttribute(ATTRIBUTE, user);
		Cookie cookie = new Cookie(TemporaryAccountService.COOKIE, accounts.token(user));
		cookie.setHttpOnly(true);
		cookie.setSecure(request.isSecure());
		cookie.setAttribute("SameSite", "Lax");
		cookie.setPath("/");
		cookie.setMaxAge((int) TemporaryAccountService.LIFETIME.toSeconds());
		response.addCookie(cookie);
		return user;
	}
}
