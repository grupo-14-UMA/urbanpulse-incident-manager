package es.uma.urbanpulse.context.auth;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtTypeValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

/** Validates the tokens of the incident service (ADR-0016). This service never issues them. */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

	private static final int MIN_SECRET_BYTES = 32;

	@Bean
	SecurityFilterChain apiSecurity(
			HttpSecurity http, SecurityErrorHandlers errorHandlers, ManagementPortRequestMatcher managementPortMatcher)
			throws Exception {
		http
			// Stateless API authenticated with bearer tokens: no session and no cookies, so no CSRF.
			.csrf((csrf) -> csrf.disable())
			.sessionManagement((session) -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests((requests) -> requests
				.requestMatchers(managementPortMatcher).permitAll()
				.requestMatchers("/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**", "/error").permitAll()
				.requestMatchers(HttpMethod.GET, "/api/context/incidents/*")
					.hasAnyRole("OPERATOR", "TECHNICIAN", "ADMINISTRATOR")
				.requestMatchers(HttpMethod.GET, "/api/context/datasets").hasAnyRole("OPERATOR", "ADMINISTRATOR")
				.anyRequest().authenticated())
			.oauth2ResourceServer((resourceServer) -> resourceServer
				.jwt((jwt) -> jwt.jwtAuthenticationConverter(roleFromTokenConverter()))
				.authenticationEntryPoint(errorHandlers)
				.accessDeniedHandler(errorHandlers))
			.exceptionHandling((exceptions) -> exceptions
				.authenticationEntryPoint(errorHandlers)
				.accessDeniedHandler(errorHandlers));
		return http.build();
	}

	@Bean
	JwtDecoder jwtDecoder(@Value("${urbanpulse.security.jwt-secret:}") String secret) {
		byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
		if (bytes.length < MIN_SECRET_BYTES) {
			throw new IllegalStateException(
					"JWT_SECRET must be set to a value of at least " + MIN_SECRET_BYTES + " bytes");
		}
		SecretKey key = new SecretKeySpec(bytes, "HmacSHA256");
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtTypeValidator.jwt(),
				new JwtTimestampValidator(),
				new JwtClaimValidator<String>(JwtClaimNames.SUB, SecurityConfiguration::isUuid)));
		return decoder;
	}

	private static boolean isUuid(String subject) {
		if (subject == null) {
			return false;
		}
		try {
			UUID.fromString(subject);
			return true;
		}
		catch (IllegalArgumentException exception) {
			return false;
		}
	}

	private static JwtAuthenticationConverter roleFromTokenConverter() {
		JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
		authorities.setAuthoritiesClaimName("role");
		authorities.setAuthorityPrefix("ROLE_");
		JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
		converter.setJwtGrantedAuthoritiesConverter(authorities);
		return converter;
	}

}
