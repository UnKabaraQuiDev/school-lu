package lu.kbra.school_lu.service;

import org.springframework.core.MethodParameter;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import lu.kbra.school_lu.data.CurrentUser;
import lu.kbra.school_lu.data.CurrentUser.Temporary;
import lu.kbra.school_lu.db.data.UserData;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class CurrentUserArgumentResolver implements HandlerMethodArgumentResolver {

	private final UserService userService;
	private final TrainingAccounts trainingAccounts;

	@Override
	public boolean supportsParameter(final MethodParameter parameter) {
		return parameter.hasParameterAnnotation(CurrentUser.class) && UserData.class.isAssignableFrom(parameter.getParameterType());
	}

	@Override
	public Object resolveArgument(
			final MethodParameter parameter,
			final ModelAndViewContainer mavContainer,
			final NativeWebRequest webRequest,
			final WebDataBinderFactory binderFactory) {

		final Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

		if (authentication != null && authentication.isAuthenticated() && !(authentication instanceof AnonymousAuthenticationToken)) {
			final UserData user = this.userService.get(authentication);
			if (!user.isEnabled() || user.isSuspended())
				throw new AccessDeniedException("Account access disabled");
			webRequest.setAttribute("audit.actor", "user:" + user.getId(), 0);
			webRequest.setAttribute("audit.targetUserId", user.getId(), 0);
			return user;
		}
		final Temporary temporary = parameter.getParameterAnnotation(CurrentUser.class).temporary();
		if (temporary == Temporary.DENY) {
			throw new AccessDeniedException("User is not authenticated");
		}
		final UserData temporaryUser = this.trainingAccounts.current(webRequest.getNativeRequest(HttpServletRequest.class),
				webRequest.getNativeResponse(HttpServletResponse.class),
				temporary == Temporary.CREATE);
		webRequest.setAttribute("audit.actor", "temporary:" + temporaryUser.getId(), 0);
		webRequest.setAttribute("audit.targetUserId", temporaryUser.getId(), 0);
		return temporaryUser;
	}
}
