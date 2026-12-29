package lu.kbra.school_lu.config;

import java.time.Clock;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import lu.kbra.school_lu.service.IpRateLimiter;
import lu.kbra.school_lu.service.TemporaryAccountService;
import lu.kbra.school_lu.service.UserService;

import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties(RateLimitProperties.class)
public class SecurityConfig {

	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

	@Bean
	SecurityFilterChain securityFilterChain(
			final HttpSecurity http,
			@Qualifier("corsConfigurationSource") final CorsConfigurationSource source,
			final UserService userService,
			final lu.kbra.school_lu.service.AuditService audit,
			final IpRateLimiter limiter,
			@Value("${app.security.remember-me.sk}") final String rememberMeSk)
			throws Exception {
		return http.addFilterBefore(new RateLimitFilter(limiter, source), CorsFilter.class)
				.addFilterAfter(new AccountAccessFilter(userService),
						org.springframework.security.web.authentication.AnonymousAuthenticationFilter.class)
				.cors(cors -> cors.configurationSource(source))
				.csrf(csrf -> csrf.csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
						.csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
						.ignoringRequestMatchers(
								PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/issues/grafana/{id}/status"),
								PathPatternRequestMatcher.withDefaults().matcher("/management/grafana/**")))
				.authorizeHttpRequests(auth -> auth.requestMatchers("/actuator/health", "/actuator/prometheus")
						.permitAll()
						.requestMatchers("/login", "/register", "/logout", "/error", "/csrf", "/p/**")
						.permitAll()
						.requestMatchers("/learn/**", "/history/**", "/me")
						.permitAll()
						.requestMatchers(HttpMethod.GET, "/issues/grafana", "/issues/grafana/", "/issues/grafana/list")
						.permitAll()
						.requestMatchers(HttpMethod.POST, "/issues/grafana/{id}/status")
						.permitAll()
						.requestMatchers(HttpMethod.POST, "/issues", "/ci/index/exams", "/ci/index/exercises")
						.permitAll()
						.requestMatchers(HttpMethod.GET, "/subjects/**", "/sections/list", "/tags/list", "/tags/*")
						.permitAll()
						.requestMatchers("/management/grafana/**")
						.permitAll()
						.anyRequest()
						.authenticated())
				.formLogin(form -> form.loginPage("/login")
						.failureHandler((request, response, exception) -> response.setStatus(HttpServletResponse.SC_UNAUTHORIZED))
						.successHandler((request, response, authentication) -> {
							userService.updateLastLogin(authentication);
							response.setStatus(HttpServletResponse.SC_OK);
							SecurityConfig.log.info("User: {} logged in from {} [{}]",
									authentication.getName(),
									request.getRemoteAddr(),
									request.getRemoteHost());
						})
						.permitAll())
				.logout(logout -> logout.logoutSuccessHandler((request, response, authentication) -> {
					if (authentication != null) {
						var account = userService.optGet(authentication);
						audit.recordAs(lu.kbra.school_lu.data.LogType.LOGOUT,
								"User logged out",
								"",
								account.map(lu.kbra.school_lu.db.data.UserData::getId).orElse(null),
								"user:" + account.map(user -> user.getId().toString()).orElse(authentication.getName()));
						SecurityConfig.log.info("User: {} logged out from {} [{}]",
								authentication.getName(),
								request.getRemoteAddr(),
								request.getRemoteHost());
					}

					response.setStatus(HttpServletResponse.SC_OK);
				}).clearAuthentication(true).deleteCookies(TemporaryAccountService.COOKIE))
				.rememberMe(remember -> remember.userDetailsService(userService)
						.tokenValiditySeconds(60 * 60 * 24 * 30) // 30 days
						.key(rememberMeSk))
				.build();
	}

	@Bean
	CorsConfigurationSource corsConfigurationSource(@Value("${app.cors.urls}") final List<String> hosts) {
		SecurityConfig.log.info("Allowing origins: {}", hosts);

		final CorsConfiguration configuration = new CorsConfiguration();

		configuration.setAllowedOrigins(hosts);
		configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));
		configuration.setAllowedHeaders(List.of("Content-Type", "X-XSRF-TOKEN"));
		configuration.setExposedHeaders(List.of("Retry-After"));
		configuration.setAllowCredentials(true);

		final UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", configuration);

		return source;
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	SecurityContextRepository securityContextRepository() {
		return new HttpSessionSecurityContextRepository();
	}

	@Bean
	AuthenticationManager authenticationManager(final AuthenticationConfiguration configuration) throws Exception {
		return configuration.getAuthenticationManager();
	}

}
