package es.uma.urbanpulse.auth;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

import es.uma.urbanpulse.user.Role;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {

	static final Duration TOKEN_LIFETIME = Duration.ofDays(7);

	@Bean
	SecurityFilterChain apiSecurity(
			HttpSecurity http, SecurityErrorHandlers errorHandlers, ManagementPortRequestMatcher managementPortMatcher)
			throws Exception {
		http
			// Stateless API authenticated with bearer tokens: no session and no cookies, so no CSRF.
			.csrf((csrf) -> csrf.disable())
			.sessionManagement((session) -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			// Uses the Spring MVC CORS mappings of ManagementPanelCorsConfiguration.
			.cors(Customizer.withDefaults())
			.authorizeHttpRequests((requests) -> requests
				.requestMatchers(managementPortMatcher).permitAll()
				.requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
				.requestMatchers("/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**", "/error").permitAll()
				.requestMatchers(HttpMethod.POST, "/api/reports", "/api/reports/*/photos", "/api/incidents")
				.hasRole(Role.CITIZEN.name())
				.requestMatchers(HttpMethod.GET, "/api/reports/mine", "/api/incidents/nearby")
				.hasRole(Role.CITIZEN.name())
				.requestMatchers(HttpMethod.GET, "/api/incidents/*/reports")
				.hasAnyRole(Role.OPERATOR.name(), Role.TECHNICIAN.name())
				.requestMatchers(HttpMethod.POST, "/api/incidents/*/photos")
				.hasAnyRole(Role.CITIZEN.name(), Role.TECHNICIAN.name())
				.requestMatchers(HttpMethod.GET, "/api/incidents/assigned").hasRole(Role.TECHNICIAN.name())
				.requestMatchers(HttpMethod.GET, "/api/incidents/mine").hasRole(Role.CITIZEN.name())
				.requestMatchers(HttpMethod.POST, "/api/incidents/*/validate", "/api/incidents/*/reject",
						"/api/incidents/*/assign", "/api/incidents/*/merge", "/api/reports/*/split").hasRole(Role.OPERATOR.name())
				.requestMatchers(HttpMethod.PUT, "/api/incidents/*/priority").hasRole(Role.OPERATOR.name())
				.requestMatchers(HttpMethod.POST, "/api/incidents/*/start", "/api/incidents/*/resolve")
					.hasRole(Role.TECHNICIAN.name())
				// After the rules of each action: any other role, present or future, gets no access to incidents
				// or reports.
				.requestMatchers("/api/incidents/**", "/api/reports/**")
				.hasAnyRole(Role.CITIZEN.name(), Role.OPERATOR.name(), Role.TECHNICIAN.name())
				.requestMatchers("/api/technicians/**").hasRole(Role.OPERATOR.name())
				.requestMatchers("/api/dashboard/**").hasAnyRole(Role.OPERATOR.name(), Role.TECHNICIAN.name())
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
	AuthTokens authTokens(@Value("${urbanpulse.security.jwt-secret:}") String secret) {
		return new AuthTokens(secret, TOKEN_LIFETIME, Clock.systemUTC());
	}

	@Bean
	JwtDecoder jwtDecoder(AuthTokens authTokens) {
		return authTokens.decoder();
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	private static JwtAuthenticationConverter roleFromTokenConverter() {
		JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
		authorities.setAuthoritiesClaimName(AuthTokens.ROLE_CLAIM);
		authorities.setAuthorityPrefix("ROLE_");
		JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
		converter.setJwtGrantedAuthoritiesConverter(authorities);
		return converter;
	}

}
