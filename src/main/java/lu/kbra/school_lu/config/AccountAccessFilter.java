package lu.kbra.school_lu.config;

import java.io.IOException;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import lu.kbra.school_lu.service.UserService;

import jakarta.servlet.*;
import jakarta.servlet.http.*;

public class AccountAccessFilter extends OncePerRequestFilter {
	private final UserService users;

	public AccountAccessFilter(UserService users) {
		this.users = users;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException,
				IOException {
		var auth = SecurityContextHolder.getContext().getAuthentication();
		if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
			var user = users.optGet(auth);
			if (user.isEmpty() || !user.get().isEnabled() || user.get().isSuspended()) {
				SecurityContextHolder.clearContext();
				var session = request.getSession(false);
				if (session != null)
					session.invalidate();
				response.sendError(401, "Account access disabled");
				return;
			}
		}
		chain.doFilter(request, response);
	}
}
