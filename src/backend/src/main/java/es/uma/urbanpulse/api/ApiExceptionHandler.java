package es.uma.urbanpulse.api;

import static es.uma.urbanpulse.api.RequestLog.ContextKey.CURRENT_STATUS;
import static es.uma.urbanpulse.api.RequestLog.ContextKey.EMAIL;
import static es.uma.urbanpulse.api.RequestLog.ContextKey.FIELDS;
import static es.uma.urbanpulse.api.RequestLog.ContextKey.INCIDENT_ID;
import static es.uma.urbanpulse.api.RequestLog.ContextKey.REASON;
import static es.uma.urbanpulse.api.RequestLog.context;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import es.uma.urbanpulse.auth.EmailAlreadyRegisteredException;
import es.uma.urbanpulse.auth.InvalidCredentialsException;
import es.uma.urbanpulse.auth.InvalidSessionException;
import es.uma.urbanpulse.incident.InvalidStatusTransitionException;
import es.uma.urbanpulse.incident.PhotoStorageUnavailableException;
import es.uma.urbanpulse.incident.api.IncidentAccessDeniedException;
import es.uma.urbanpulse.incident.api.IncidentNotFoundException;
import es.uma.urbanpulse.incident.api.IncidentPhotoNotFoundException;
import es.uma.urbanpulse.incident.api.InvalidCategoryException;
import es.uma.urbanpulse.incident.api.InvalidIncidentPhotoException;
import es.uma.urbanpulse.incident.api.InvalidIncidentRequestException;
import es.uma.urbanpulse.report.GroupingConflictException;
import es.uma.urbanpulse.report.ReportConflictException;
import es.uma.urbanpulse.report.api.ReportNotFoundException;
import jakarta.servlet.http.HttpServletRequest;

/** Turns every exception into the {@link ApiErrorResponse} contract and logs it once through {@link RequestLog}. */
@RestControllerAdvice
public class ApiExceptionHandler {

	static final String INVALID_REQUEST_MESSAGE = "La solicitud contiene datos no válidos.";
	static final String NOT_FOUND_MESSAGE = "El recurso solicitado no existe.";
	static final String NOT_VALID_MESSAGE = "La solicitud no es válida.";
	static final String UNEXPECTED_MESSAGE = "Algo ha fallado en UrbanPulse. Inténtalo de nuevo en unos minutos.";

	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException exception,
			HttpServletRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		exception.getBindingResult().getFieldErrors().forEach(error ->
				errors.putIfAbsent(error.getField(),
						error.isBindingFailure() ? "Formato no válido." : error.getDefaultMessage()));
		RequestLog.rejected(request, 400, exception, context(FIELDS, errors.keySet()));
		return ResponseEntity.badRequest()
				.body(new ApiErrorResponse(INVALID_REQUEST_MESSAGE, errors));
	}

	@ExceptionHandler(HandlerMethodValidationException.class)
	public ResponseEntity<ApiErrorResponse> handleParameterValidation(HandlerMethodValidationException exception,
			HttpServletRequest request) {
		Map<String, String> errors = new LinkedHashMap<>();
		exception.getParameterValidationResults().forEach(result -> result.getResolvableErrors()
				.forEach(error -> errors.putIfAbsent(
						result.getMethodParameter().getParameterName(), error.getDefaultMessage())));
		RequestLog.rejected(request, 400, exception, context(FIELDS, errors.keySet()));
		return ResponseEntity.badRequest()
				.body(new ApiErrorResponse(INVALID_REQUEST_MESSAGE, errors));
	}

	@ExceptionHandler({ InvalidCategoryException.class, InvalidIncidentPhotoException.class })
	public ResponseEntity<ApiErrorResponse> handleBadRequestDomainException(RuntimeException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 400, exception);
		return ResponseEntity.badRequest()
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	public ResponseEntity<ApiErrorResponse> handleMaxUploadSizeExceeded(MaxUploadSizeExceededException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 400, exception);
		return ResponseEntity.badRequest()
				.body(new ApiErrorResponse("Cada fotografía puede ocupar como máximo 5 MB.", Map.of()));
	}

	@ExceptionHandler({ MissingServletRequestPartException.class, MultipartException.class })
	public ResponseEntity<ApiErrorResponse> handleMultipartError(Exception exception, HttpServletRequest request) {
		RequestLog.rejected(request, 400, exception);
		return ResponseEntity.badRequest()
				.body(new ApiErrorResponse("Debes adjuntar al menos una fotografía.", Map.of()));
	}

	@ExceptionHandler({ IncidentNotFoundException.class, IncidentPhotoNotFoundException.class,
			ReportNotFoundException.class })
	public ResponseEntity<ApiErrorResponse> handleNotFound(RuntimeException exception, HttpServletRequest request) {
		RequestLog.rejected(request, 404, exception);
		return ResponseEntity.status(HttpStatus.NOT_FOUND)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(EmailAlreadyRegisteredException.class)
	public ResponseEntity<ApiErrorResponse> handleEmailAlreadyRegistered(EmailAlreadyRegisteredException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 409, exception);
		return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(InvalidCredentialsException.class)
	public ResponseEntity<ApiErrorResponse> handleInvalidCredentials(InvalidCredentialsException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 401, exception,
				context(EMAIL, exception.getMaskedEmail()).and(REASON, exception.getReason()));
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(InvalidSessionException.class)
	public ResponseEntity<ApiErrorResponse> handleInvalidSession(InvalidSessionException exception,
			HttpServletRequest request) {
		RequestLog.unauthenticated(request);
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ApiErrorResponse> handleUnreadableBody(HttpMessageNotReadableException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 400, exception);
		return ResponseEntity.badRequest()
				.body(new ApiErrorResponse("El cuerpo de la solicitud no contiene JSON válido.", Map.of()));
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	public ResponseEntity<ApiErrorResponse> handleArgumentTypeMismatch(MethodArgumentTypeMismatchException exception,
			HttpServletRequest request) {
		String parameter = exception.getName();
		RequestLog.rejected(request, 400, exception, context(FIELDS, List.of(parameter)));
		return ResponseEntity.badRequest()
				.body(new ApiErrorResponse(INVALID_REQUEST_MESSAGE, Map.of(parameter, "Formato no válido.")));
	}

	@ExceptionHandler(InvalidIncidentRequestException.class)
	public ResponseEntity<ApiErrorResponse> handleInvalidIncidentRequest(InvalidIncidentRequestException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 400, exception, context(FIELDS, List.of(exception.getField())));
		return ResponseEntity.badRequest()
				.body(new ApiErrorResponse(exception.getMessage(),
						Map.of(exception.getField(), exception.getFieldMessage())));
	}

	@ExceptionHandler(IncidentAccessDeniedException.class)
	public ResponseEntity<ApiErrorResponse> handleIncidentAccessDenied(IncidentAccessDeniedException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 403, exception);
		return ResponseEntity.status(HttpStatus.FORBIDDEN)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(AccessDeniedException.class)
	public ResponseEntity<ApiErrorResponse> handleAccessDenied(AccessDeniedException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 403, exception);
		return ResponseEntity.status(HttpStatus.FORBIDDEN)
				.body(new ApiErrorResponse(ApiErrorResponse.FORBIDDEN_MESSAGE, Map.of()));
	}

	@ExceptionHandler(InvalidStatusTransitionException.class)
	public ResponseEntity<ApiErrorResponse> handleInvalidTransition(InvalidStatusTransitionException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 409, exception,
				context(INCIDENT_ID, exception.getIncidentId()).and(CURRENT_STATUS, exception.getCurrentStatus()));
		return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(ReportConflictException.class)
	public ResponseEntity<ApiErrorResponse> handleReportConflict(ReportConflictException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 409, exception, context(INCIDENT_ID, exception.getIncidentId()));
		return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(GroupingConflictException.class)
	public ResponseEntity<ApiErrorResponse> handleGroupingConflict(GroupingConflictException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 409, exception, context(INCIDENT_ID, exception.getIncidentId()));
		return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	@ExceptionHandler(OptimisticLockingFailureException.class)
	public ResponseEntity<ApiErrorResponse> handleConcurrentChange(OptimisticLockingFailureException exception,
			HttpServletRequest request) {
		Object incidentId = exception instanceof ObjectOptimisticLockingFailureException locking
				? locking.getIdentifier() : null;
		RequestLog.rejected(request, 409, exception, context(INCIDENT_ID, incidentId));
		return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ApiErrorResponse(
						"Otra persona ha cambiado esta incidencia. Recárgala e inténtalo de nuevo.", Map.of()));
	}

	@ExceptionHandler(PhotoStorageUnavailableException.class)
	public ResponseEntity<ApiErrorResponse> handlePhotoStorageUnavailable(PhotoStorageUnavailableException exception,
			HttpServletRequest request) {
		RequestLog.rejected(request, 503, exception, context(REASON, exception.getReason()));
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
				.body(new ApiErrorResponse(exception.getMessage(), Map.of()));
	}

	/** The client is gone, so there is no one to answer: only a DEBUG line. */
	@ExceptionHandler(AsyncRequestNotUsableException.class)
	public void handleClientAborted(AsyncRequestNotUsableException exception, HttpServletRequest request) {
		RequestLog.aborted(request);
	}

	/** Spring's own 4xx keep their status with a generic message; anything else is an unexpected 500. */
	@ExceptionHandler(Exception.class)
	public ResponseEntity<ApiErrorResponse> handleUnexpected(Exception exception, HttpServletRequest request) {
		if (exception instanceof ErrorResponse errorResponse && errorResponse.getStatusCode().is4xxClientError()) {
			HttpStatusCode status = errorResponse.getStatusCode();
			RequestLog.rejected(request, status.value(), exception);
			return ResponseEntity.status(status).body(new ApiErrorResponse(clientErrorMessage(status), Map.of()));
		}
		RequestLog.failed(request, exception);
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
				.body(new ApiErrorResponse(UNEXPECTED_MESSAGE, Map.of()));
	}

	private static String clientErrorMessage(HttpStatusCode status) {
		if (status.value() == 404) {
			return NOT_FOUND_MESSAGE;
		}
		if (status.value() == 405 || status.value() == 415) {
			return NOT_VALID_MESSAGE;
		}
		return INVALID_REQUEST_MESSAGE;
	}

}
