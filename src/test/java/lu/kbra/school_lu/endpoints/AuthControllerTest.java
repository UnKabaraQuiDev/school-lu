package lu.kbra.school_lu.endpoints;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;

import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.endpoints.AuthController.RegisterRequest;
import lu.kbra.school_lu.exceptions.UsernameAlreadyExistsException;
import lu.kbra.school_lu.service.IpRateLimiter;
import lu.kbra.school_lu.service.TemporaryAccountService;
import lu.kbra.school_lu.service.TrainingAccounts;
import lu.kbra.school_lu.service.UserService;

import jakarta.servlet.http.Cookie;

class AuthControllerTest {

	private final UserService users = mock(UserService.class);
	private final TemporaryAccountService temporary = mock(TemporaryAccountService.class);
	private final IpRateLimiter limiter = mock(IpRateLimiter.class);
	private final AuthController controller = new AuthController(users,
			new TrainingAccounts(temporary, limiter),
			limiter,
			mock(AuthenticationManager.class),
			mock(SecurityContextRepository.class));
	private final MockHttpServletRequest request = new MockHttpServletRequest();
	private final MockHttpServletResponse response = new MockHttpServletResponse();

	@AfterEach
	void clearContext() {
		SecurityContextHolder.clearContext();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(booleans = { true, false })
	void copiesOnlyOnOptInAndClearsCookieAfterRegistration(Boolean keep) throws Exception {
		request.setCookies(new Cookie(TemporaryAccountService.COOKIE, "token"));
		UserData source = new UserData(1L);
		when(temporary.resume("token")).thenReturn(Optional.of(source));
		when(users.register(anyString(), anyString(), anyString(), any())).thenReturn(new UserData(2L));
		var body = new RegisterRequest("alice", "a@example.com", "password", "password", keep);

		assertEquals(201, controller.register(body, request, response).getStatusCode().value());
		verify(users).register("alice", "a@example.com", "password", Boolean.TRUE.equals(keep) ? source : null);
		Cookie cleared = response.getCookie(TemporaryAccountService.COOKIE);
		assertNotNull(cleared);
		assertEquals(0, cleared.getMaxAge());
		assertEquals("/", cleared.getPath());
	}

	@Test
	void preservesCookieWhenRegistrationFails() throws Exception {
		request.setCookies(new Cookie(TemporaryAccountService.COOKIE, "token"));
		when(users.register(anyString(), anyString(), anyString(), any())).thenThrow(new UsernameAlreadyExistsException());
		var body = new RegisterRequest("alice", "a@example.com", "password", "password", true);
		assertEquals(409, controller.register(body, request, response).getStatusCode().value());
		assertNull(response.getCookie(TemporaryAccountService.COOKIE));
	}
}
