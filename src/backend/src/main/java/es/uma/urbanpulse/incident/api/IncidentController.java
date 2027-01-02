package es.uma.urbanpulse.incident.api;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import es.uma.urbanpulse.api.ApiErrorResponse;
import es.uma.urbanpulse.auth.AuthTokens;
import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.incident.IncidentPhotoService;
import es.uma.urbanpulse.incident.IncidentService;
import es.uma.urbanpulse.report.ReportGroupingService;
import es.uma.urbanpulse.report.ReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@RequestMapping("/api/incidents")
@Tag(name = "Incidencias", description = "Registro y consulta de incidencias urbanas.")
public class IncidentController {

	private static final Set<String> MAP_BOUNDS_PARAMETERS = Set.of("west", "south", "east", "north");

	private static final String INVALID_DATA = "La solicitud contiene datos no válidos.";
	private static final String NOT_ALLOWED = ApiErrorResponse.FORBIDDEN_MESSAGE;
	private static final String NOT_FOUND = "La incidencia no existe.";
	private static final String CONFLICT = "El estado actual no admite la acción, o la incidencia ha cambiado.";

	private final IncidentService incidentService;
	private final IncidentPhotoService incidentPhotoService;
	private final ReportService reportService;
	private final ReportGroupingService groupingService;

	public IncidentController(IncidentService incidentService, IncidentPhotoService incidentPhotoService,
			ReportService reportService, ReportGroupingService groupingService) {
		this.incidentService = incidentService;
		this.incidentPhotoService = incidentPhotoService;
		this.reportService = reportService;
		this.groupingService = groupingService;
	}

	@PostMapping
	@Operation(summary = "Registrar una incidencia (solo ciudadanos)",
			description = "Equivale a enviar un reporte sin incidentId a /api/reports. "
					+ "El ciudadano que la registra se toma del token, nunca del cuerpo.")
	@ApiResponses({
			@ApiResponse(responseCode = "201", description = "Incidencia creada."),
			@ApiResponse(
					responseCode = "400",
					description = "La solicitud contiene datos no válidos.",
					content = @Content(
							mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(
					responseCode = "403",
					description = "Solo los ciudadanos pueden registrar incidencias.",
					content = @Content(
							mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public ResponseEntity<IncidentResponse> create(@Valid @RequestBody CreateIncidentRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		TokenSubject caller = AuthTokens.subjectOf(jwt);
		UUID incidentId = reportService.submit(request.toReport(), caller).report().incidentId();
		IncidentResponse created = incidentService.findById(incidentId, caller);
		return ResponseEntity.created(URI.create("/api/incidents/" + created.id())).body(created);
	}

	@GetMapping
	@Operation(summary = "Listar incidencias con filtros y cursor",
			description = "Devuelve hasta 100 incidencias. Operadores ven todas; ciudadanos solo aquellas en las que tienen un reporte; técnicos solo las asignadas. "
					+ "Usa nextCursor para avanzar sin degradación en páginas profundas. Los límites west, south, east y north se envían a /api/incidents/map.")
	@ApiResponses({
			@ApiResponse(
					responseCode = "200",
					description = "Página de incidencias con cursor de continuación."),
			@ApiResponse(
					responseCode = "400",
					description = "Los filtros o el cursor no son válidos, o se enviaron límites del mapa a la ruta de lista.",
					content = @Content(
							mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED,
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentPageResponse list(
			@Valid @ParameterObject @ModelAttribute IncidentQueryParameters query,
			HttpServletRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		if (request.getParameterMap().keySet().stream().anyMatch(MAP_BOUNDS_PARAMETERS::contains)) {
			throw new InvalidIncidentRequestException("mapBounds",
					"Los límites west, south, east y north solo se admiten en /api/incidents/map.");
		}
		return incidentService.findPage(query, AuthTokens.subjectOf(jwt));
	}

	@GetMapping("/map")
	@Operation(summary = "Consultar las incidencias del área visible del mapa",
			description = "Devuelve hasta 500 incidencias activas dentro del rectángulo WGS 84. "
					+ "Admite filtros de estado, categoría, prioridad y fecha; truncated indica si hay más resultados.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Incidencias encontradas en el área del mapa."),
			@ApiResponse(responseCode = "400", description = "Los límites del área no son válidos.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED,
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentMapResponse map(
			@Valid @ParameterObject @ModelAttribute IncidentMapQueryParameters query,
			@AuthenticationPrincipal Jwt jwt) {
		return incidentService.findWithinBounds(query, AuthTokens.subjectOf(jwt));
	}

	@GetMapping("/nearby")
	@Operation(summary = "Buscar incidencias abiertas cerca de un punto (solo ciudadanos)",
			description = "Devuelve hasta 10 incidencias abiertas a 200 m como máximo del punto que el ciudadano marca en el "
					+ "mapa, de la más cercana a la más lejana, para que se sume a una en lugar de duplicarla.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Incidencias abiertas cercanas."),
			@ApiResponse(responseCode = "400", description = "Las coordenadas no son válidas.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED,
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public List<NearbyIncidentResponse> nearby(
			@RequestParam @DecimalMin(value = "-90", message = "La latitud debe estar entre -90 y 90.")
			@DecimalMax(value = "90", message = "La latitud debe estar entre -90 y 90.") Double latitude,
			@RequestParam @DecimalMin(value = "-180", message = "La longitud debe estar entre -180 y 180.")
			@DecimalMax(value = "180", message = "La longitud debe estar entre -180 y 180.") Double longitude,
			@AuthenticationPrincipal Jwt jwt) {
		return incidentService.findNearby(latitude, longitude, AuthTokens.subjectOf(jwt));
	}

	@GetMapping("/{id}")
	@Operation(summary = "Consultar una incidencia por identificador")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Incidencia encontrada."),
			@ApiResponse(
					responseCode = "400",
					description = "El identificador no es válido.",
					content = @Content(
							mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED,
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(
					responseCode = "404",
					description = "La incidencia no existe.",
					content = @Content(
							mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentResponse findById(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
		return incidentService.findById(id, AuthTokens.subjectOf(jwt));
	}

	@GetMapping("/assigned")
	@Operation(summary = "Listar trabajos asignados al técnico actual")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Trabajos asignados abiertos."),
			@ApiResponse(responseCode = "403", description = "Solo los técnicos pueden consultar sus trabajos.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public AssignedIncidentPageResponse assigned(
			@RequestParam(defaultValue = "0") @Min(value = 0, message = "La página no puede ser negativa.") int page,
			@RequestParam(defaultValue = "20") @Min(value = 1, message = "El tamaño debe estar entre 1 y 50.")
			@Max(value = 50, message = "El tamaño debe estar entre 1 y 50.") int size,
			@AuthenticationPrincipal Jwt jwt) {
		return incidentService.findAssigned(AuthTokens.subjectOf(jwt), page, size);
	}

	@GetMapping("/mine")
	@Operation(summary = "Listar las incidencias registradas por el ciudadano actual",
			description = "Devuelve todas las incidencias del ciudadano del token, incluidas las rechazadas y resueltas, "
					+ "de la más reciente a la más antigua. El ciudadano se toma siempre del token; no se acepta userId.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Página de incidencias del ciudadano."),
			@ApiResponse(responseCode = "400", description = "Página o tamaño no válidos.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = "Solo los ciudadanos pueden consultar sus incidencias.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public CitizenIncidentPageResponse mine(
			@RequestParam(defaultValue = "0") @Min(value = 0, message = "La página no puede ser negativa.") int page,
			@RequestParam(defaultValue = "20") @Min(value = 1, message = "El tamaño debe estar entre 1 y 50.")
			@Max(value = 50, message = "El tamaño debe estar entre 1 y 50.") int size,
			@AuthenticationPrincipal Jwt jwt) {
		return incidentService.findMine(AuthTokens.subjectOf(jwt), page, size);
	}

	@PostMapping("/{id}/validate")
	@Operation(summary = "Validar una incidencia (solo operadores)",
			description = "REPORTED pasa a VALIDATED. Puede fijar la prioridad en el mismo paso. "
					+ "El cuerpo es opcional.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Incidencia validada."),
			@ApiResponse(responseCode = "400", description = INVALID_DATA, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = NOT_FOUND, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "409", description = CONFLICT, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentResponse validate(@PathVariable UUID id,
			@Valid @RequestBody(required = false) ValidateIncidentRequest request, @AuthenticationPrincipal Jwt jwt) {
		return incidentService.validate(id, request == null ? ValidateIncidentRequest.EMPTY : request,
				AuthTokens.subjectOf(jwt));
	}

	@PostMapping("/{id}/reject")
	@Operation(summary = "Rechazar una incidencia (solo operadores)",
			description = "REPORTED pasa a REJECTED, un estado final. El motivo es obligatorio.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Incidencia rechazada."),
			@ApiResponse(responseCode = "400", description = INVALID_DATA, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = NOT_FOUND, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "409", description = CONFLICT, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentResponse reject(@PathVariable UUID id, @Valid @RequestBody RejectIncidentRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return incidentService.reject(id, request, AuthTokens.subjectOf(jwt));
	}

	@PostMapping("/{id}/assign")
	@Operation(summary = "Asignar una incidencia a un técnico (solo operadores)",
			description = "VALIDATED pasa a ASSIGNED. No hay reasignación.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Incidencia asignada."),
			@ApiResponse(responseCode = "400", description = INVALID_DATA, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = NOT_FOUND, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "409", description = CONFLICT, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentResponse assign(@PathVariable UUID id, @Valid @RequestBody AssignIncidentRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return incidentService.assign(id, request, AuthTokens.subjectOf(jwt));
	}

	@PostMapping("/{id}/merge")
	@Operation(summary = "Fusionar otra incidencia en esta (solo operadores)",
			description = "Los reportes y las fotografías de sourceIncidentId pasan a esta incidencia, que conserva sus datos. "
					+ "La otra pasa a MERGED, un estado final. Esta puede estar en cualquier estado abierto; la otra, solo en "
					+ "REPORTED o VALIDATED. La distancia entre ellas no importa.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Incidencias fusionadas. Devuelve la que se conserva."),
			@ApiResponse(responseCode = "400", description = INVALID_DATA, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "Alguna de las dos incidencias no existe.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "409",
					description = "El estado de alguna de las dos no lo admite, o son la misma incidencia.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentResponse merge(@PathVariable UUID id, @Valid @RequestBody MergeIncidentRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return groupingService.merge(id, request.sourceIncidentId(), AuthTokens.subjectOf(jwt));
	}

	@PutMapping("/{id}/priority")
	@Operation(summary = "Cambiar la prioridad de una incidencia (solo operadores)",
			description = "Solo en VALIDATED, ASSIGNED o IN_PROGRESS. No cambia el estado ni escribe en el historial. "
					+ "La justificación sustituye a la anterior.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Prioridad cambiada."),
			@ApiResponse(responseCode = "400", description = INVALID_DATA, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = NOT_FOUND, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "409", description = CONFLICT, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentResponse changePriority(@PathVariable UUID id,
			@Valid @RequestBody ChangePriorityRequest request, @AuthenticationPrincipal Jwt jwt) {
		return incidentService.changePriority(id, request, AuthTokens.subjectOf(jwt));
	}

	@PostMapping("/{id}/start")
	@Operation(summary = "Empezar a trabajar en una incidencia (solo el técnico asignado)",
			description = "ASSIGNED pasa a IN_PROGRESS.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Incidencia en curso."),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = NOT_FOUND, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "409", description = CONFLICT, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentResponse start(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
		return incidentService.start(id, AuthTokens.subjectOf(jwt));
	}

	@PostMapping("/{id}/resolve")
	@Operation(summary = "Resolver una incidencia (solo el técnico asignado)",
			description = "IN_PROGRESS pasa a RESOLVED, un estado final. La nota de resolución es obligatoria.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Incidencia resuelta."),
			@ApiResponse(responseCode = "400", description = INVALID_DATA, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = NOT_FOUND, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "409", description = CONFLICT, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentResponse resolve(@PathVariable UUID id, @Valid @RequestBody ResolveIncidentRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		return incidentService.resolve(id, request, AuthTokens.subjectOf(jwt));
	}

	@GetMapping("/{id}/history")
	@Operation(summary = "Leer el historial de estados de una incidencia",
			description = "Devuelve el historial completo de cambios de estado, del más antiguo al más reciente, sin paginar: "
					+ "el ciclo de vida de la incidencia lo acota. "
					+ "Lo leen los operadores, el técnico asignado y los ciudadanos con un reporte en ella. "
					+ "Indica el rol de quien hizo cada cambio, nunca su nombre ni su identificador.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Historial de la incidencia."),
			@ApiResponse(responseCode = "403", description = NOT_ALLOWED, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = NOT_FOUND, content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public List<StatusChangeResponse> history(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
		return incidentService.findHistory(id, AuthTokens.subjectOf(jwt));
	}

	@PostMapping(path = "/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@Operation(
			summary = "Adjuntar fotografías a una incidencia (técnico asignado)",
			description = "Permite al técnico asignado adjuntar hasta 3 fotografías por incidencia (JPEG, PNG o WebP, máximo 5 MB cada una). "
					+ "También acepta las de un ciudadano con un reporte en ella y las guarda en su reporte, hasta que la app móvil use /api/reports/{id}/photos.")
	@ApiResponses({
			@ApiResponse(responseCode = "201", description = "Fotografías almacenadas."),
			@ApiResponse(responseCode = "400", description = "El tipo, tamaño o número de fotografías no es válido.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = "Sin permiso para adjuntar fotografías a esta incidencia.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "La incidencia no existe.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "503", description = "El servicio de fotografías no está disponible: no se ha guardado ninguna.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public ResponseEntity<List<IncidentPhotoResponse>> uploadPhotos(
			@PathVariable UUID id,
			@RequestParam(name = "photos", required = false) List<MultipartFile> photos,
			@AuthenticationPrincipal Jwt jwt) {
		List<IncidentPhotoResponse> uploaded = incidentPhotoService.upload(id, photos, AuthTokens.subjectOf(jwt));
		return ResponseEntity.status(HttpStatus.CREATED).body(uploaded);
	}

	@GetMapping("/{id}/photos/{photoId}")
	@Operation(summary = "Descargar una fotografía de una incidencia",
			description = "Redirige a una URL que deja de funcionar a los 5 minutos. Los ciudadanos solo pueden descargar las de sus reportes y las del técnico; los técnicos, las de las incidencias que tienen asignadas.")
	@ApiResponses({
			@ApiResponse(responseCode = "302", description = "Redirección a la fotografía.", content = @Content),
			@ApiResponse(responseCode = "403", description = "Sin permiso para ver esta fotografía.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "La incidencia o la fotografía no existe.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "503", description = "El almacenamiento de fotografías no está configurado.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public ResponseEntity<Void> downloadPhoto(
			@PathVariable UUID id,
			@PathVariable UUID photoId,
			@AuthenticationPrincipal Jwt jwt) {
		URI location = incidentPhotoService.temporaryUrl(id, photoId, AuthTokens.subjectOf(jwt));
		return ResponseEntity.status(HttpStatus.FOUND)
				.location(location)
				// The URL expires, so every view has to ask for a new one.
				.cacheControl(CacheControl.noStore())
				.build();
	}

}
