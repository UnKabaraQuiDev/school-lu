package lu.kbra.school_lu.endpoints;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

import lu.kbra.school_lu.data.UserPermissionType;
import lu.kbra.school_lu.db.data.IssueData;
import lu.kbra.school_lu.db.data.IssueData.Kind;
import lu.kbra.school_lu.db.data.IssueData.Status;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.db.table.IssueTable;
import lu.kbra.school_lu.endpoints.IssueController.ChangeStatus;
import lu.kbra.school_lu.endpoints.IssueController.Receipt;
import lu.kbra.school_lu.endpoints.IssueController.Report;
import lu.kbra.school_lu.service.IpRateLimiter;
import lu.kbra.school_lu.service.UserPermissionService;

class IssueControllerTest {
	private final IssueTable issues = mock(IssueTable.class);
	private final IpRateLimiter limiter = mock(IpRateLimiter.class);
	private final UserPermissionService permissions = mock(UserPermissionService.class);
	private final IssueController controller = new IssueController(issues,
			Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
			limiter,
			permissions,
			"test-key",
			"grafana-admin");
	private final MockHttpServletRequest request = new MockHttpServletRequest();
	private final MockHttpServletResponse response = new MockHttpServletResponse();

	@Test
	void savesPendingReportBeforeReturningItsId() {
		String reference = "CB/PHYSI/2009/SUMMER_NORMAL_VFRENCH/2/statement";
		when(issues.insertAndReload(any(IssueData.class))).thenAnswer(call -> {
			IssueData row = call.getArgument(0);
			assertEquals(reference, row.getReference());
			assertEquals(Kind.CROP, row.getKind());
			assertEquals("", row.getMessage());
			assertEquals("Cut off", row.getComment());
			assertEquals(Instant.EPOCH, row.getSubmittedAt());
			assertFalse(row.isNotified());
			row.setId(42L);
			return row;
		});
		Receipt receipt = controller.submit(new Report(reference, Kind.CROP, null, " Cut off "), request, response);
		assertEquals(new Receipt(42L, Status.SUBMITTED), receipt);
		verify(limiter).check(request, response, IpRateLimiter.Action.REPORT);
	}

	@Test
	void requiresTextForOther() {
		assertThrows(ResponseStatusException.class, () -> controller.submit(new Report("/", Kind.OTHER, "  ", null), request, response));
		verifyNoInteractions(issues);
	}

	@Test
	void statusChangesRequireIssueManagement() {
		UserData user = new UserData();
		IssueData row = new IssueData();
		row.setStatus(Status.SUBMITTED);
		when(issues.byId(42L)).thenReturn(Optional.of(row));
		doThrow(new AccessDeniedException("Denied")).doNothing()
				.when(permissions)
				.requireAllPermissions(user, UserPermissionType.MANAGE_ISSUE);
		assertThrows(AccessDeniedException.class, () -> controller.update(user, 42L, new ChangeStatus(Status.INVALID)));
		assertEquals(Status.SUBMITTED, row.getStatus());
		assertEquals(new Receipt(42L, Status.RESOLVED), controller.update(user, 42L, new ChangeStatus(Status.RESOLVED)));
		verify(issues).update(row);
	}

	@Test
	void grafanaRequiresBothSecretAndAuthorizedUser() {
		assertThrows(ResponseStatusException.class, () -> controller.grafanaList(null, "grafana-admin", "ALL"));
		assertThrows(ResponseStatusException.class, () -> controller.grafanaList("wrong", "grafana-admin", "ALL"));
		assertThrows(ResponseStatusException.class,
				() -> controller.grafanaUpdate("test-key", "viewer", 42L, new ChangeStatus(Status.RESOLVED)));
		verifyNoInteractions(issues);
		IssueData row = new IssueData();
		when(issues.byStatus(Status.SUBMITTED)).thenReturn(List.of(row));
		when(issues.byId(42L)).thenReturn(Optional.of(row));
		assertEquals(List.of(row), controller.grafanaList("test-key", "grafana-admin", "SUBMITTED"));
		assertEquals(new Receipt(42L, Status.RESOLVED),
				controller.grafanaUpdate("test-key", "grafana-admin", 42L, new ChangeStatus(Status.RESOLVED)));
		verify(issues).update(row);
	}

}
