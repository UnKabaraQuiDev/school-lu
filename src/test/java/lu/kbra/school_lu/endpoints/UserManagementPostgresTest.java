package lu.kbra.school_lu.endpoints;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.*;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.ConfigurableWebApplicationContext;

import lu.kbra.school_lu.SlMain;
import lu.kbra.school_lu.data.ExerciseStatus;
import lu.kbra.school_lu.data.UserPermissionType;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.service.*;

import jakarta.servlet.Filter;

@EnabledIfEnvironmentVariable(named = "SCHOOL_LU_TEST_DB_PORT", matches = "[0-9]+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UserManagementPostgresTest {
	private final String database = "management_test_" + UUID.randomUUID().toString().replace("-", "");
	private ConfigurableWebApplicationContext context;
	private Connection connection;
	private MockMvc mvc;
	private UserManagementService management;
	private UserService users;
	private TemporaryAccountService temporary;

	@BeforeAll
	void start() throws Exception {
		String port = System.getenv("SCHOOL_LU_TEST_DB_PORT");
		String password = System.getenv().getOrDefault("SCHOOL_LU_TEST_DB_PASSWORD", "sync-test");
		context = (ConfigurableWebApplicationContext) SpringApplication.run(SlMain.class,
				"--server.address=127.0.0.1",
				"--server.port=0",
				"--management.server.port=0",
				"--pclib.db.postgres-main.host=127.0.0.1",
				"--pclib.db.postgres-main.port=" + port,
				"--pclib.db.postgres-main.password=" + password,
				"--pclib.db.postgres-main.name=" + database,
				"--app.security.remember-me.sk=management-test",
				"--app.grafana.issue-key=management-test-key",
				"--app.grafana.issue-user=management-admin",
				"--TRUSTED_PROXY_REGEX=203[.]0[.]113[.]10|192[.]0[.]2[.]13");
		connection = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + database, "postgres", password);
		mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
		management = context.getBean(UserManagementService.class);
		users = context.getBean(UserService.class);
		temporary = context.getBean(TemporaryAccountService.class);
	}

	@AfterAll
	void stop() throws Exception {
		if (connection != null)
			connection.close();
		if (context != null)
			context.close();
		try (var c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + System.getenv("SCHOOL_LU_TEST_DB_PORT") + "/postgres",
				"postgres",
				System.getenv().getOrDefault("SCHOOL_LU_TEST_DB_PASSWORD", "sync-test")); var s = c.createStatement()) {
			s.execute("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)");
		}
	}

	private MockHttpServletRequestBuilder grafana(MockHttpServletRequestBuilder request) {
		return request.header("X-Issue-Management-Key", "management-test-key").header("X-Grafana-User", "management-admin");
	}

	private long number(String sql) throws SQLException {
		try (var s = connection.createStatement(); var r = s.executeQuery(sql)) {
			assertTrue(r.next());
			return r.getLong(1);
		}
	}

	private UserData account(String name) throws Exception {
		return users.register(name, name + "@example.org", "test-password", null);
	}

	private MockHttpSession session(UserData user) {
		var security = SecurityContextHolder.createEmptyContext();
		security.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user.getUsername(), "unused", List.of()));
		var session = new MockHttpSession();
		session.setAttribute("SPRING_SECURITY_CONTEXT", security);
		return session;
	}

	@Test
	void realHttpRequestsUseClientBeyondBothTrustedProxyHops() throws Exception {
		int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
		var client = java.net.http.HttpClient.newHttpClient();
		var limiter = context.getBean(IpRateLimiter.class);
		for (String chain : List.of("198.51.100.81, 203.0.113.10, 192.0.2.13",
				"198.51.100.82, 198.51.100.99, 203.0.113.10, 192.0.2.13",
				"2001:db8::81, 203.0.113.10, 192.0.2.13")) {
			var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + "/tags/list"))
					.header("X-Forwarded-For", chain)
					.header("X-Real-IP", "198.51.100.250")
					.header("X-Forwarded-Proto", "https")
					.GET()
					.build();
			assertEquals(200, client.send(request, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode());
		}
		for (String expected : List.of("198.51.100.81", "198.51.100.99", "2001:db8::81"))
			assertEquals(1,
					limiter.snapshot(IpRateLimiter.Action.REQUEST, IpRateLimiter.Window.TEN_MINUTES, expected, "", 100)
							.getFirst()
							.current());
		for (String absent : List.of("198.51.100.82", "198.51.100.250", "203.0.113.10", "192.0.2.13"))
			assertTrue(limiter.snapshot(IpRateLimiter.Action.REQUEST, IpRateLimiter.Window.TEN_MINUTES, absent, "", 100).isEmpty());
	}

	@Test
	void selectedUserHistoryIncludesUnnamedSharedPartsAndMatchingHistoryCount() throws Exception {
		var user = account("history-selector");
		var other = account("other-selector");
		var temp = temporary.create();
		long part = number("INSERT INTO exam_part(name) VALUES (NULL) RETURNING id");
		long exercise = number("INSERT INTO exercise(exam_part_id,exercise_index) VALUES (" + part + ",1) RETURNING id");
		try (var stmt = connection.createStatement()) {
			stmt.executeUpdate("INSERT INTO section(name) VALUES ('sel-CI'),('sel-CB')");
			stmt.executeUpdate("INSERT INTO subject(section_id,name) SELECT id,'ENGLA' FROM section WHERE name LIKE 'sel-%'");
			stmt.executeUpdate(
					"INSERT INTO exam(subject_id,year,season,subtype) SELECT id,2022,'SUMMER','NORMAL' FROM subject WHERE section_id IN (SELECT id FROM section WHERE name LIKE 'sel-%')");
			stmt.executeUpdate("INSERT INTO exam_part_exam(exam_part_id,exam_id) SELECT " + part
					+ ",id FROM exam WHERE subject_id IN (SELECT id FROM subject WHERE section_id IN (SELECT id FROM section WHERE name LIKE 'sel-%'))");
		}
		management.history(user.getId(), exercise, ExerciseStatus.SUCCESS, null, false, "test-admin");
		management.history(temp.getId(), exercise, ExerciseStatus.FAILED, null, false, "test-admin");
		var history = management.history(user.getId(), 0, 100, "test-admin");
		assertEquals(1, history.size());
		assertEquals("SUCCESS", history.getFirst().get("status"));
		assertTrue(history.getFirst().get("exams").toString().contains("sel-CI/ENGLA/2022"));
		assertTrue(history.getFirst().get("exams").toString().contains("sel-CB/ENGLA/2022"));
		assertTrue(management.history(other.getId(), 0, 100, "test-admin").isEmpty());
		assertEquals("FAILED", management.history(temp.getId(), 0, 100, "test-admin").getFirst().get("status"));
		var search = management.search(user.getEmail(), "ALL", 0, 50, "test-admin").getFirst();
		assertEquals(1L, ((Number) search.get("historyCount")).longValue());
		assertTrue(search.get("label").toString().contains(user.getUsername()));
		assertTrue(search.get("label").toString().contains("#" + user.getId()));
		mvc.perform(grafana(get("/management/grafana/users/{id}/history", user.getId())))
				.andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].userId").value(user.getId()));
	}

	@Test
	void requiresBothGrafanaKeyAndConfiguredIdentityAndKeepsCsrfForBrowserWrites() throws Exception {
		var user = account("scope-test");
		mvc.perform(get("/management/grafana/users")).andExpect(status().isForbidden());
		mvc.perform(get("/management/grafana/rate-limits")).andExpect(status().isForbidden());
		mvc.perform(grafana(get("/management/grafana/rate-limits")))
				.andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].threshold").value(600));
		mvc.perform(grafana(get("/management/grafana/rate-limits")).param("window", "invalid")).andExpect(status().isBadRequest());
		mvc.perform(
				get("/management/grafana/users").header("X-Issue-Management-Key", "management-test-key").header("X-Grafana-User", "viewer"))
				.andExpect(status().isForbidden());
		mvc.perform(
				post("/management/grafana/users/{id}/access", user.getId()).contentType("application/json").content("{\"enabled\":false}"))
				.andExpect(status().isForbidden());
		mvc.perform(get("/management/users").session(session(user))).andExpect(status().isForbidden());
		management.permission(user.getId(), UserPermissionType.MANAGE_USER_ACCESS, true, "test-admin");
		mvc.perform(get("/management/users").session(session(user))).andExpect(status().isOk());
		mvc.perform(get("/management/users/{id}/permissions", user.getId()).session(session(user))).andExpect(status().isForbidden());
		mvc.perform(post("/management/users/{id}/access", user.getId()).session(session(user))
				.contentType("application/json")
				.content("{\"enabled\":false}")).andExpect(status().isForbidden());
		mvc.perform(grafana(post("/management/grafana/users/{id}/access", user.getId())).contentType("application/json").content("{}"))
				.andExpect(status().isBadRequest());
		mvc.perform(grafana(get("/management/grafana/users")).param("limit", "201")).andExpect(status().isBadRequest());
		var csrf = mvc.perform(get("/csrf").session(session(user))).andReturn().getResponse().getCookie("XSRF-TOKEN");
		assertNotNull(csrf);
		mvc.perform(post("/management/users/{id}/access", user.getId()).session(session(user))
				.cookie(csrf)
				.header("X-XSRF-TOKEN", csrf.getValue())
				.contentType("application/json")
				.content("{\"enabled\":true}")).andExpect(status().isOk());
		mvc.perform(post("/management/users/{id}/permissions", user.getId()).session(session(user))
				.cookie(csrf)
				.header("X-XSRF-TOKEN", csrf.getValue())
				.contentType("application/json")
				.content("{\"permission\":\"MANAGE_USER_PERMISSION\",\"grant\":true}")).andExpect(status().isForbidden());
	}

	@Test
	void suspendsTemporaryTokensAndImmediatelyRevokesAuthenticatedSessions() throws Exception {
		var user = account("access-test");
		var existingSession = session(user);
		mvc.perform(grafana(post("/management/grafana/users/{id}/access", user.getId())).contentType("application/json")
				.content("{\"enabled\":false}")).andExpect(status().isOk());
		assertFalse(users.loadUserByUsername(user.getUsername()).isEnabled());
		mvc.perform(get("/me").session(existingSession)).andExpect(status().isUnauthorized());
		assertTrue(existingSession.isInvalid());
		management.access(user.getId(), true, "test-admin");
		assertTrue(users.loadUserByUsername(user.getUsername()).isEnabled());
		var temp = temporary.create();
		String token = temporary.token(temp);
		management.access(temp.getId(), false, "grafana:management-admin");
		assertTrue(temporary.resume(token).isEmpty());
		assertThrows(org.springframework.web.server.ResponseStatusException.class, () -> temporary.link(temp.getUsername()));
		management.access(temp.getId(), true, "grafana:management-admin");
		assertTrue(temporary.resume(token).orElseThrow().isFake());
		assertEquals(0, number("SELECT count(*) FROM \"user\" WHERE id=" + temp.getId() + " AND enabled"));
		var results = management.search(temp.getUsername(), "TEMPORARY", 0, 50, "test-admin");
		assertEquals(1, results.size());
		assertEquals(true, results.getFirst().get("enabled"));
		assertFalse(results.toString().contains(token));
		assertFalse(results.toString().contains("password"));
		var emailResults = management.search(user.getEmail(), "REGISTERED", 0, 50, "test-admin");
		assertEquals(user.getId(), ((Number) emailResults.getFirst().get("id")).longValue());
		assertTrue(management.search("%", "ALL", 0, 50, "test-admin").isEmpty());
	}

	@Test
	void editsPermissionsAndHistoryWithAtomicAuditsAndNoCredentials() throws Exception {
		var user = account("history-test");
		long part = number("INSERT INTO exam_part(name) VALUES ('Management test') RETURNING id");
		long exercise = number("INSERT INTO exercise(exam_part_id,exercise_index) VALUES (" + part + ",1) RETURNING id");
		mvc.perform(grafana(post("/management/grafana/users/{id}/permissions", user.getId())).contentType("application/json")
				.content("{\"permission\":\"MANAGE_EXERCISE\",\"grant\":true}")).andExpect(status().isOk());
		assertTrue(context.getBean(UserPermissionService.class).getPermissions(user).contains(UserPermissionType.MANAGE_EXERCISE));
		management.permission(user.getId(), UserPermissionType.MANAGE_EXERCISE, false, "grafana:management-admin");
		assertFalse(context.getBean(UserPermissionService.class).getPermissions(user).contains(UserPermissionType.MANAGE_EXERCISE));
		context.getBean(UserPermissionService.class)
				.setPermissions(user, java.util.EnumSet.of(UserPermissionType.EDIT_TAG, UserPermissionType.EDIT_EXERCISE));
		assertEquals(java.util.EnumSet.of(UserPermissionType.EDIT_TAG, UserPermissionType.EDIT_EXERCISE),
				context.getBean(UserPermissionService.class).getPermissions(user));
		Instant timestamp = Instant.parse("2026-01-02T03:04:05Z");
		management.history(user.getId(), exercise, ExerciseStatus.SUCCESS, timestamp, false, "grafana:management-admin");
		var history = management.history(user.getId(), 0, 100, "test-admin");
		assertEquals(1, history.size());
		assertEquals("SUCCESS", history.getFirst().get("status"));
		assertEquals(timestamp.toString(), history.getFirst().get("timestamp"));
		mvc.perform(
				grafana(post("/management/grafana/users/{id}/history/{exerciseId}", user.getId(), exercise)).contentType("application/json")
						.content("{\"status\":\"FAILED\"}"))
				.andExpect(status().isOk());
		assertEquals(1, number("SELECT count(*) FROM user_exercise WHERE user_id=" + user.getId() + " AND status='FAILED'"));
		long audits = number("SELECT count(*) FROM log WHERE target_user_id=" + user.getId());
		assertThrows(org.springframework.web.server.ResponseStatusException.class,
				() -> management.history(user.getId(), Long.MAX_VALUE, ExerciseStatus.SKIP, null, false, "test-admin"));
		assertEquals(audits, number("SELECT count(*) FROM log WHERE target_user_id=" + user.getId()));
		// A failed audit insert must roll back the mutation as well.
		assertThrows(IllegalStateException.class, () -> management.access(user.getId(), false, "x".repeat(201)));
		assertTrue(users.loadUserByUsername(user.getUsername()).isEnabled());
		mvc.perform(grafana(post("/management/grafana/users/{id}/history/{exerciseId}/remove", user.getId(), exercise)))
				.andExpect(status().isOk());
		assertTrue(management.history(user.getId(), 0, 100, "test-admin").isEmpty());
		assertEquals(1, management.historyEntry(user.getId(), exercise, "test-admin").size());
		var logs = management.logs(user.getId(), 0, 200);
		assertTrue(logs.stream().anyMatch(row -> "ACCOUNT_CREATED".equals(row.get("type"))));
		assertTrue(logs.stream()
				.anyMatch(row -> "HISTORY_CHANGED".equals(row.get("type")) && "grafana:management-admin".equals(row.get("actor"))));
		assertTrue(logs.stream().anyMatch(row -> "PERMISSION_CHANGED".equals(row.get("type"))));
		assertFalse(logs.toString().contains("test-password"));
		assertFalse(logs.toString().contains(user.getPasswordHash()));
		var csrf = mvc.perform(get("/csrf").session(session(user))).andReturn().getResponse().getCookie("XSRF-TOKEN");
		assertNotNull(csrf);
		mvc.perform(put("/learn/success").session(session(user))
				.cookie(csrf)
				.header("X-XSRF-TOKEN", csrf.getValue())
				.contentType("application/json")
				.content(Long.toString(exercise))).andExpect(status().isAccepted());
		var ownLogs = management.logs(user.getId(), 0, 200);
		assertTrue(ownLogs.stream()
				.anyMatch(row -> "HISTORY_CHANGED".equals(row.get("type")) && ("user:" + user.getId()).equals(row.get("actor"))));
		assertTrue(ownLogs.stream()
				.anyMatch(row -> "USER_ACTION".equals(row.get("type")) && ("user:" + user.getId()).equals(row.get("actor"))));
	}
}
