package lu.kbra.school_lu.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import lu.kbra.school_lu.db.data.IssueData;
import lu.kbra.school_lu.db.table.IssueTable;

class IssueNotificationsTest {
	@Test
	void retriesFailedPublishAndPreservesConcurrentStatusChange() throws Exception {
		IssueTable issues = mock(IssueTable.class);
		IssueData issue = new IssueData();
		issue.setId(5L);
		issue.setStatus(IssueData.Status.SUBMITTED);
		issue.setKind(IssueData.Kind.CONTENT);
		issue.setSubmittedAt(Instant.EPOCH);
		issue.setReference("CB/PHYSI/");
		issue.setMessage("Date erronée");
		issue.setComment("Check the year");
		when(issues.byNotified(false, 10)).thenReturn(List.of(issue));
		IssueData updated = new IssueData();
		updated.setStatus(IssueData.Status.RESOLVED);
		when(issues.byId(5L)).thenReturn(Optional.of(updated));

		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		AtomicReference<String> body = new AtomicReference<>();
		AtomicReference<String> auth = new AtomicReference<>();
		server.createContext("/reports", exchange -> {
			try (exchange) {
				auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
				String previous = body.getAndSet(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				exchange.sendResponseHeaders(previous == null ? 503 : 200, -1);
			}
		});
		server.start();
		try {
			IssueNotifications notifications = new IssueNotifications(issues,
					"http://127.0.0.1:" + server.getAddress().getPort() + "/reports",
					"test-token");
			notifications.deliver();
			verify(issues, never()).update(any(IssueData.class));
			notifications.deliver();
			verify(issues).update(updated);
			assertTrue(updated.isNotified());
			assertEquals(IssueData.Status.RESOLVED, updated.getStatus());
			assertEquals("Bearer test-token", auth.get());
			for (String value : List.of("#5", "SUBMITTED", "CONTENT", "1970-01-01", "CB/PHYSI/", "Date erronée", "Check the year")) {
				assertTrue(body.get().contains(value));
			}
		} finally {
			server.stop(0);
		}
	}
}
