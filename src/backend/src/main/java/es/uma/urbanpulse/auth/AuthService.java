package es.uma.urbanpulse.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import es.uma.urbanpulse.observability.BusinessMetrics;
import es.uma.urbanpulse.user.Role;
import es.uma.urbanpulse.user.User;
import es.uma.urbanpulse.user.UserRepository;
import es.uma.urbanpulse.user.UserResponse;

@Service
public class AuthService {

	private static final Logger log = LoggerFactory.getLogger(AuthService.class);

	private final UserRepository userRepository;
	private final PasswordEncoder passwordEncoder;
	private final AuthTokens authTokens;
	private final BusinessMetrics businessMetrics;
	/** Compared against when the email is unknown, so both failures take the same time. */
	private final String unknownUserHash;

	public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, AuthTokens authTokens,
			BusinessMetrics businessMetrics) {
		this.userRepository = userRepository;
		this.passwordEncoder = passwordEncoder;
		this.authTokens = authTokens;
		this.businessMetrics = businessMetrics;
		this.unknownUserHash = passwordEncoder.encode("unknown-user-placeholder");
	}

	@Transactional
	public AuthResponse register(RegisterRequest request) {
		String email = User.normalizeEmail(request.email());
		if (userRepository.existsByEmail(email)) {
			throw new EmailAlreadyRegisteredException();
		}
		User user = new User(request.name().trim(), email, passwordEncoder.encode(request.password()), Role.CITIZEN);
		try {
			user = userRepository.saveAndFlush(user);
		}
		catch (DataIntegrityViolationException exception) {
			throw new EmailAlreadyRegisteredException();
		}
		log.atInfo().setMessage("Citizen registered")
				.addKeyValue("userId", user.getId())
				.addKeyValue("email", EmailMask.mask(email))
				.log();
		return authResponse(user);
	}

	@Transactional(readOnly = true)
	public AuthResponse login(LoginRequest request) {
		String email = User.normalizeEmail(request.email());
		User user = userRepository.findByEmail(email).orElse(null);
		// BCrypt only reads the first 72 bytes, so a longer password could match one that starts like it.
		boolean tooLong = Passwords.exceedsBcryptLimit(request.password());
		String hash = user == null || tooLong ? unknownUserHash : user.getPasswordHash();
		boolean matches = passwordEncoder.matches(request.password(), hash);
		if (user == null || tooLong || !matches) {
			businessMetrics.loginFailed();
			throw new InvalidCredentialsException(EmailMask.mask(email),
					user == null ? "unknown email" : tooLong ? "password too long" : "wrong password");
		}
		return authResponse(user);
	}

	/** Exchanges a still-valid token for a fresh one, read from the current state of the user. */
	@Transactional(readOnly = true)
	public AuthResponse refresh(TokenSubject subject) {
		User user = userRepository.findById(subject.userId()).orElseThrow(InvalidSessionException::new);
		return authResponse(user);
	}

	private AuthResponse authResponse(User user) {
		IssuedToken issued = authTokens.issue(user.getId(), user.getRole());
		return new AuthResponse(issued.token(), issued.expiresAt(), UserResponse.from(user));
	}

}
