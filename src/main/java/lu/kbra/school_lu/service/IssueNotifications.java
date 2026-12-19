package lu.kbra.school_lu.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import lu.kbra.school_lu.db.data.IssueData;
import lu.kbra.school_lu.db.table.IssueTable;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class IssueNotifications {

	private final IssueTable issues;
	private final URI topic;
	private final String token;
	private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

	public IssueNotifications(
			final IssueTable issues,
			@Value("${app.ntfy.url:}") final String url,
			@Value("${app.ntfy.token:}") final String token) {
		this.issues = issues;
		this.topic = url.isBlank() ? null : URI.create(url);
		this.token = token == null || token.isBlank() ? null : token;
		if (this.topic == null) {
			IssueNotifications.log.warn("Issue notifications are queued until app.ntfy.url is configured");
		}
	}

	// The database holds pending deliveries across restarts. Never hold a lock during the HTTP call.
	@Scheduled(fixedDelay = 10000)
	public void deliver() {
		if (this.topic == null) {
			return;
		}
		for (final IssueData issue : this.issues.byNotified(false, 10)) {
			try {
				this.send(issue);
			} catch (final InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				return;
			} catch (IOException | IllegalArgumentException error) {
				IssueNotifications.log
						.warn("ntfy delivery for issue {} failed ({}), will retry", issue.getId(), error.getClass().getSimpleName());
				return;
			}
			synchronized (this.issues) {
				// Reload in case an administrator changed the status during delivery.
				this.issues.byId(issue.getId()).ifPresent(current -> {
					current.setNotified(true);
					this.issues.update(current);
				});
			}
		}
	}

	private void send(final IssueData issue) throws IOException, InterruptedException {
		final String body = """
				Issue #%s (%s)
				Submitted: %s
				Reference: %s
				Type: %s
				Message: %s
				Comment: %s
				""".formatted(issue.getId(),
				issue.getStatus(),
				issue.getSubmittedAt(),
				issue.getReference(),
				issue.getKind(),
				issue.getMessage(),
				issue.getComment());
		final HttpRequest.Builder request = HttpRequest.newBuilder(this.topic)
				.timeout(Duration.ofSeconds(5))
				.header("Title", "School.lu issue #" + issue.getId())
				.header("Content-Type", "text/plain; charset=utf-8")
				.POST(HttpRequest.BodyPublishers.ofString(body));
		if (this.token != null && !this.token.isBlank()) {
			request.header("Authorization", "Bearer " + this.token);
		}
		final int status = this.client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
		if (status / 100 != 2) {
			throw new IOException("ntfy returned " + status);
		}
	}
}
