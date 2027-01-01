package es.uma.urbanpulse.audit;

import java.io.IOException;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
class AuditSecurityErrorHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

	private static final Logger log = LoggerFactory.getLogger(AuditSecurityErrorHandlers.class);
	private final ObjectMapper objectMapper;

	AuditSecurityErrorHandlers(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
	}

	@Override
	public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
			throws IOException {
		write(response, HttpServletResponse.SC_UNAUTHORIZED, "Necesitas iniciar sesión para consultar la auditoría.");
	}

	@Override
	public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException exception)
			throws IOException {
		log.atWarn().setMessage("Audit access denied")
				.addKeyValue("path", request.getRequestURI()).addKeyValue("status", 403).log();
		write(response, HttpServletResponse.SC_FORBIDDEN, "No tienes permiso para consultar la auditoría.");
	}

	private void write(HttpServletResponse response, int status, String message) throws IOException {
		response.setStatus(status);
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		objectMapper.writeValue(response.getOutputStream(),
				new AuditApiExceptionHandler.ApiErrorResponse(message, Map.of()));
	}

}
