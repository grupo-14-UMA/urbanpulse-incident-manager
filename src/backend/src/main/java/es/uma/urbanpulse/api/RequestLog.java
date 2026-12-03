package es.uma.urbanpulse.api;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The single place that logs requests rejected, unauthenticated, aborted or failed, so that the
 * exception handler and the security handlers write identical lines (docs/observability.md#logs).
 */
public final class RequestLog {

	private static final Logger log = LoggerFactory.getLogger(RequestLog.class);

	private static final String ROLE_PREFIX = "ROLE_";

	private RequestLog() {
	}

	/** One WARN line for a request rejected with a 4xx, with the caller and the given context keys. */
	public static void rejected(HttpServletRequest request, int status, Throwable error, Map<String, ?> context) {
		LoggingEventBuilder event = withRequest(log.atWarn().setMessage("Request rejected"), request)
				.addKeyValue("status", status)
				.addKeyValue("errorType", error.getClass().getSimpleName());
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.isAuthenticated()
				&& !(authentication instanceof AnonymousAuthenticationToken)) {
			event = event.addKeyValue("userId", authentication.getName())
					.addKeyValue("role", roleOf(authentication));
		}
		for (Map.Entry<String, ?> entry : context.entrySet()) {
			event = event.addKeyValue(entry.getKey(), entry.getValue());
		}
		event.log();
	}

	/** One DEBUG line for a 401 caused by a missing, expired or invalid token. */
	public static void unauthenticated(HttpServletRequest request) {
		withRequest(log.atDebug().setMessage("Request unauthenticated"), request).log();
	}

	/** One DEBUG line for a request whose client disconnected before the response was written. */
	public static void aborted(HttpServletRequest request) {
		withRequest(log.atDebug().setMessage("Request aborted"), request).log();
	}

	/** One ERROR line, with stack trace, for an unexpected failure answered with 500. */
	public static void failed(HttpServletRequest request, Throwable error) {
		withRequest(log.atError().setMessage("Request failed"), request)
				.addKeyValue("status", 500)
				.addKeyValue("errorType", error.getClass().getSimpleName())
				.setCause(error)
				.log();
	}

	private static LoggingEventBuilder withRequest(LoggingEventBuilder event, HttpServletRequest request) {
		return event.addKeyValue("method", request.getMethod()).addKeyValue("path", request.getRequestURI());
	}

	private static String roleOf(Authentication authentication) {
		return authentication.getAuthorities().stream()
				.map(GrantedAuthority::getAuthority)
				.filter(authority -> authority.startsWith(ROLE_PREFIX))
				.map(authority -> authority.substring(ROLE_PREFIX.length()))
				.findFirst()
				.orElse(null);
	}

}
