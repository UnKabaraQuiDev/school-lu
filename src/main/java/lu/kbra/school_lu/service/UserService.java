package lu.kbra.school_lu.service;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import lu.kbra.pclib.db.impl.DeferredDBTransaction;
import lu.kbra.school_lu.db.data.UserConfigData;
import lu.kbra.school_lu.db.data.UserData;
import lu.kbra.school_lu.db.data.UserExerciseData;
import lu.kbra.school_lu.db.table.UserConfigTable;
import lu.kbra.school_lu.db.table.UserExerciseTable;
import lu.kbra.school_lu.db.table.UserTable;
import lu.kbra.school_lu.exceptions.EmailAlreadyExistsException;
import lu.kbra.school_lu.exceptions.UsernameAlreadyExistsException;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class UserService implements UserDetailsService {

	private final AuditService audit;

	private UserData created(UserData user) {
		audit.record(lu.kbra.school_lu.data.LogType.ACCOUNT_CREATED, "Account created", "userId=" + user.getId(), user.getId());
		return user;
	}

	private final UserTable userTable;
	private final UserExerciseTable userExerciseTable;
	private final UserConfigTable userConfigTable;
	private final PasswordEncoder passwordEncoder;

	public UserData get(final String name) {
		return this.userTable.byUsername(name).orElseThrow(() -> new UsernameNotFoundException("User not found"));
	}

	public Optional<UserData> optGet(final String name) {
		return this.userTable.byUsername(name);
	}

	public UserData get(final UserDetails auth) {
		return this.userTable.byUsername(auth.getUsername()).orElseThrow(() -> new UsernameNotFoundException("User not found"));
	}

	public Optional<UserData> optGet(final UserDetails auth) {
		return this.userTable.byUsername(auth.getUsername());
	}

	public UserData get(final Authentication auth) {
		return this.userTable.byUsername(auth.getName()).orElseThrow(() -> new UsernameNotFoundException("User not found"));
	}

	public Optional<UserData> optGet(final Authentication auth) {
		return this.userTable.byUsername(auth.getName());
	}

	public UserData register(String username, String email, final String password, final UserData progressSource)
			throws UsernameAlreadyExistsException,
				EmailAlreadyExistsException {
		username = username.trim();
		email = email.trim().toLowerCase(Locale.ROOT);

		if (this.userTable.existsByUsername(username)) {
			throw new UsernameAlreadyExistsException();
		}

		if (email.endsWith(UserData.TEMPORARY_DOMAIN) || this.userTable.existsByEmail(email)) {
			throw new EmailAlreadyExistsException();
		}

		final String passwordHash = this.passwordEncoder.encode(password);

		final UserData user = new UserData(username, email, passwordHash);
		user.setEnabled(true);

		if (progressSource == null || !progressSource.isFake()) {
			return created(this.userTable.insertAndReload(user));
		}

		try (DeferredDBTransaction transaction = this.userTable.getDatabase().createTransaction()) {
			final UserData registered = transaction.use(this.userTable).insertAndReload(user);
			final UserExerciseTable exercises = transaction.use(this.userExerciseTable);
			final UserConfigTable configs = transaction.use(this.userConfigTable);

			exercises.insertAll(exercises.byUser(progressSource)
					.stream()
					.map(row -> new UserExerciseData(registered.getId(), row.getExerciseId(), row.getTimestamp(), row.getStatus()))
					.toList());
			configs.insertAll(configs.byUser(progressSource)
					.stream()
					.map(row -> new UserConfigData(registered.getId(), row.getKey(), row.getValue()))
					.toList());

			transaction.commit();
			return created(registered);
		}
	}

	public void updateLastLogin(final Authentication authentication) {
		final String username = authentication.getName();

		final UserData user = this.userTable.byUsername(username).orElseThrow();

		user.setLastLogin(Instant.now());
		this.userTable.updateAndReload(user);
		audit.record(lu.kbra.school_lu.data.LogType.LOGIN, "User logged in", "userId=" + user.getId(), user.getId());
	}

	@Override
	public UserDetails loadUserByUsername(final String username) throws UsernameNotFoundException {
		final UserData userData = this.userTable.byUsername(username).orElseThrow(() -> new UsernameNotFoundException("User not found"));
		return new User(userData
				.getUsername(), userData.getPasswordHash(), userData.isEnabled() && !userData.isSuspended(), true, true, true, List.of());
	}

}
