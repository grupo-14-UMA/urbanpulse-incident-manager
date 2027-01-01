package es.uma.urbanpulse.context.auth;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.actuate.endpoint.web.WebServerNamespace;
import org.springframework.boot.web.server.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

/** Permits only the exposed Actuator endpoints on the separately bound management server. */
@Component
class ManagementPortRequestMatcher implements RequestMatcher, ApplicationListener<ServletWebServerInitializedEvent> {

	private static final Set<String> PUBLIC_ENDPOINTS = Set.of(
		"/actuator/health", "/actuator/info", "/actuator/prometheus");

	private final AtomicInteger managementPort = new AtomicInteger(-1);

	@Override
	public void onApplicationEvent(ServletWebServerInitializedEvent event) {
		if (WebServerNamespace.MANAGEMENT.getValue().equals(event.getApplicationContext().getServerNamespace())) {
			managementServerStarted(event.getWebServer().getPort());
		}
	}

	void managementServerStarted(int port) {
		this.managementPort.set(port);
	}

	@Override
	public boolean matches(HttpServletRequest request) {
		int port = this.managementPort.get();
		return port > 0 && request.getLocalPort() == port && PUBLIC_ENDPOINTS.contains(request.getServletPath());
	}

}
