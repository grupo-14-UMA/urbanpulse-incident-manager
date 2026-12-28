package es.uma.urbanpulse.api;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import es.uma.urbanpulse.auth.AuthTokens;
import es.uma.urbanpulse.auth.TokenSubject;
import jakarta.servlet.http.HttpServletRequest;

/**
 * The single place that logs requests rejected, unauthenticated, aborted or failed, so that the
 * exception handler and the security handlers write identical lines (docs/observability.md#logs).
 */
public final class RequestLog {

	private static final Logger log = LoggerFactory.getLogger(RequestLog.class);

	private RequestLog() {
	}

	/** The keys a rejection may add to its line, from the allowed keys of docs/observability.md#logs. */
	public enum ContextKey {

		FIELDS("fields"),
		INCIDENT_ID("incidentId"),
		CURRENT_STATUS("currentStatus"),
		EMAIL("email"),
		REASON("reason");

		private final String key;

		ContextKey(String key) {
			this.key = key;
		}

	}

	/** What a rejection adds to its line, in insertion order. Values may be {@code null}. */
	public static final class Context {

		private final Map<String, Object> values = new LinkedHashMap<>();

		private Context() {
		}

		public Context and(ContextKey key, Object value) {
			this.values.put(key.key, value);
			return this;
		}

	}

	public static Context context(ContextKey key, Object value) {
		return new Context().and(key, value);
	}

	/** One WARN line for a request rejected with a 4xx or a 503, with the caller when there is one. */
	public static void rejected(HttpServletRequest request, int status, Throwable error) {
		rejected(request, status, error, new Context());
	}

	/** One WARN line for a request rejected with a 4xx or a 503, with the caller and the given context. */
	public static void rejected(HttpServletRequest request, int status, Throwable error, Context context) {
		LoggingEventBuilder event = withRequest(log.atWarn().setMessage("Request rejected"), request)
				.addKeyValue("status", status)
				.addKeyValue("errorType", errorType(error));
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
			TokenSubject caller = AuthTokens.subjectOf(jwt);
			event = event.addKeyValue("userId", caller.userId()).addKeyValue("role", caller.role());
		}
		for (Map.Entry<String, Object> entry : context.values.entrySet()) {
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
				.addKeyValue("errorType", errorType(error))
				.setCause(error)
				.log();
	}

	private static LoggingEventBuilder withRequest(LoggingEventBuilder event, HttpServletRequest request) {
		return event.addKeyValue("method", request.getMethod()).addKeyValue("path", request.getRequestURI());
	}

	private static String errorType(Throwable error) {
		return error.getClass().getSimpleName();
	}

}
