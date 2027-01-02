package es.uma.urbanpulse.audit;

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
		return bearer(role, UUID.randomUUID());
	}

	public static String bearer(String role, UUID userId) {
		Instant now = Instant.now();
		NimbusJwtEncoder encoder = new NimbusJwtEncoder(
				new ImmutableSecret<>(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256")));
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(userId.toString())
			.claim("role", role)
			.issuedAt(now)
			.expiresAt(now.plusSeconds(600))
			.build();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
		return "Bearer " + encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

}
