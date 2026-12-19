package lu.kbra.school_lu.endpoints;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import lu.kbra.school_lu.data.CurrentUser;
import lu.kbra.school_lu.data.CurrentUser.Temporary;
import lu.kbra.school_lu.data.UserPermissionType;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.service.TemporaryAccountService;
import lu.kbra.school_lu.service.UserConfigService;
import lu.kbra.school_lu.service.UserPermissionService;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
public class UserController {

	public record UserInfo(
			String name,
			String email,
			boolean fake,
			Instant expiresAt,
			Instant createdAt,
			Map<String, String> config,
			EnumSet<UserPermissionType> permissions) {

	}

	private final UserConfigService userConfigService;
	private final UserPermissionService userPermissionService;

	@GetMapping("/me")
	public UserInfo me(@CurrentUser(temporary = Temporary.RESUME) final UserData userData) {
		return new UserInfo(userData.getUsername(),
				userData.getEmail(),
				userData.isFake(),
				userData.isFake() ? userData.getLastLogin().plus(TemporaryAccountService.LIFETIME) : null,
				userData.getCreatedAt(),
				this.userConfigService.getConfig(userData),
				this.userPermissionService.getPermissions(userData));
	}

}
