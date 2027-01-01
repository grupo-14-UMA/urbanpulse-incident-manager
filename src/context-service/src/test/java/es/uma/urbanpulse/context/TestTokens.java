package es.uma.urbanpulse.context;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import com.nimbusds.jose.jwk.source.ImmutableSecret;

/** Issues tokens like those of the incident service. */
public final class TestTokens {

	private static final String SECRET = "test-only-jwt-secret-not-for-any-deployment";

	private TestTokens() {
	}

	public static String bearer(String role) {
		return bearer(role, SECRET, Instant.now().plusSeconds(600));
	}

	public static String expired(String role) {
		return bearer(role, SECRET, Instant.now().minusSeconds(600));
	}

	public static String signedByAnother(String role) {
		return bearer(role, "another-secret-of-at-least-thirty-two-bytes", Instant.now().plusSeconds(600));
	}

	private static String bearer(String role, String secret, Instant expiresAt) {
		NimbusJwtEncoder encoder = new NimbusJwtEncoder(
				new ImmutableSecret<>(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256")));
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(UUID.randomUUID().toString())
			.claim("role", role)
			.issuedAt(expiresAt.minusSeconds(3600))
			.expiresAt(expiresAt)
			.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
		return "Bearer " + encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

}
