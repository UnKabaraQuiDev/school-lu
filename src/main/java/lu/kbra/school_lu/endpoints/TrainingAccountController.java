package lu.kbra.school_lu.endpoints;

import java.time.Instant;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.service.TemporaryAccountService;
import lu.kbra.school_lu.service.TrainingAccounts;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class TrainingAccountController {

	private final TrainingAccounts accounts;

	public record LinkRequest(@NotNull @Pattern(regexp = "[A-Z0-9]{5}") String code) {
	}

	public record LinkedAccount(String code, Instant expiresAt) {
	}

	@PostMapping("/learn/link")
	public LinkedAccount
			link(@RequestBody @Valid final LinkRequest link, final HttpServletRequest request, final HttpServletResponse response) {
		final UserData user = this.accounts.link(request, response, link.code());
		return new LinkedAccount(user.getUsername(), user.getLastLogin().plus(TemporaryAccountService.LIFETIME));
	}
}
