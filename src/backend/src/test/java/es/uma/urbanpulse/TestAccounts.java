package es.uma.urbanpulse;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.client.RestTestClient;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

import es.uma.urbanpulse.auth.AuthResponse;

/** Gets tokens for the seeded staff accounts and for new citizens. */
public final class TestAccounts {

	public static final String OPERATOR_EMAIL = "operador@urbanpulse.test";
	public static final String TECHNICIAN_EMAIL = "tecnico1@urbanpulse.test";
	public static final String TECHNICIAN_2_EMAIL = "tecnico2@urbanpulse.test";
	public static final String ADMINISTRATOR_EMAIL = "administrador@urbanpulse.test";
	public static final String AUDITOR_EMAIL = "auditor@urbanpulse.test";
	public static final String SEEDED_PASSWORD = "urbanpulse-dev";

	private TestAccounts() {
	}

	public static AuthResponse login(RestTestClient client, String email) {
		return body(client.post()
			.uri("/api/auth/login")
			.body(Map.of("email", email, "password", SEEDED_PASSWORD))
			.exchange()
			.expectStatus()
			.isOk());
	}

	public static AuthResponse newCitizen(RestTestClient client) {
		String email = "ciudadano-" + UUID.randomUUID() + "@mail.com";
		return body(client.post()
			.uri("/api/auth/register")
			.body(Map.of("name", "Ciudadano de prueba", "email", email, "password", "contraseña-segura"))
			.exchange()
			.expectStatus()
			.isCreated());
	}

	public static String bearer(AuthResponse auth) {
		return "Bearer " + auth.token();
	}

	/** A well-signed, unexpired citizen token with any subject, to try the ones the backend never issues. */
	public static String tokenWithSubject(String subject, String secret) {
		Instant now = Instant.now();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(subject)
			.claim("role", "CITIZEN")
			.issuedAt(now)
			.expiresAt(now.plus(Duration.ofHours(1)))
			.build();
		var key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
		return new NimbusJwtEncoder(new ImmutableSecret<>(key))
			.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).type("JWT").build(), claims))
			.getTokenValue();
	}

	private static AuthResponse body(RestTestClient.ResponseSpec response) {
		AuthResponse body = response.expectBody(AuthResponse.class).returnResult().getResponseBody();
		assertThat(body).isNotNull();
		return body;
	}

}
