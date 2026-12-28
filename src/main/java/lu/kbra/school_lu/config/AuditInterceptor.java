package lu.kbra.school_lu.config;

import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.*;

import lu.kbra.school_lu.data.LogType;
import lu.kbra.school_lu.service.AuditService;

import jakarta.servlet.http.*;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class AuditInterceptor implements HandlerInterceptor {
	private final AuditService audit;

	@Override
	public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception error) {
		if (!(handler instanceof HandlerMethod) || response.getStatus() >= 400 || error != null || request.getMethod().equals("OPTIONS"))
			return;
		String path = request.getRequestURI();
		// Management writes/reads already have transactional, structured audit records.
		if (path.startsWith(request.getContextPath() + "/management"))
			return;
		if (request.getMethod().equals("GET") && !path.contains("/grafana"))
			return;
		var route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
		var ids = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
		audit.record(path.contains("/grafana") && request.getMethod().equals("GET") ? LogType.GRAFANA_READ : LogType.USER_ACTION,
				"HTTP action: " + request.getMethod() + " " + route,
				"status=" + response.getStatus() + ", identifiers=" + ids,
				(Long) request.getAttribute("audit.targetUserId"));
	}
}
