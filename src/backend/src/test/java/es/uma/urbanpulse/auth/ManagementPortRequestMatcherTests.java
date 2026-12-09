package es.uma.urbanpulse.auth;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ManagementPortRequestMatcherTests {

	@Test
	void permitsOnlyExposedActuatorEndpointsOnTheManagementPort() {
		ManagementPortRequestMatcher matcher = new ManagementPortRequestMatcher();
		matcher.managementServerStarted(8081);

		assertThat(matches(matcher, 8081, "/actuator/health")).isTrue();
		assertThat(matches(matcher, 8081, "/actuator/info")).isTrue();
		assertThat(matches(matcher, 8081, "/actuator/prometheus")).isTrue();
		assertThat(matches(matcher, 8080, "/actuator/prometheus")).isFalse();
		assertThat(matches(matcher, 8081, "/actuator/env")).isFalse();
	}

	@Test
	void doesNotPermitActuatorWhenManagementServerHasNotStartedSeparately() {
		ManagementPortRequestMatcher matcher = new ManagementPortRequestMatcher();

		assertThat(matches(matcher, 8080, "/actuator/prometheus")).isFalse();
	}

	private static boolean matches(ManagementPortRequestMatcher matcher, int port, String path) {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
		request.setLocalPort(port);
		request.setServletPath(path);
		return matcher.matches(request);
	}

}
