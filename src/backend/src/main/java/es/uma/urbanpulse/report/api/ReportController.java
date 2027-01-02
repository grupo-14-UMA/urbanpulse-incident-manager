package es.uma.urbanpulse.report.api;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import es.uma.urbanpulse.api.ApiErrorResponse;
import es.uma.urbanpulse.auth.AuthTokens;
import es.uma.urbanpulse.incident.IncidentPhotoService;
import es.uma.urbanpulse.incident.api.IncidentPhotoResponse;
import es.uma.urbanpulse.incident.api.IncidentResponse;
import es.uma.urbanpulse.report.ReportGroupingService;
import es.uma.urbanpulse.report.ReportService;
import es.uma.urbanpulse.report.ReportService.Submission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

@RestController
@Tag(name = "Reportes", description = "Envío y consulta de los reportes de los ciudadanos.")
public class ReportController {

	private static final String PAGE_MESSAGE = "La página no puede ser negativa.";
	private static final String SIZE_MESSAGE = "El tamaño debe estar entre 1 y 50.";

	private final ReportService reportService;
	private final ReportGroupingService groupingService;
	private final IncidentPhotoService photoService;

	public ReportController(ReportService reportService, ReportGroupingService groupingService,
			IncidentPhotoService photoService) {
		this.reportService = reportService;
		this.groupingService = groupingService;
		this.photoService = photoService;
	}

	@PostMapping("/api/reports")
	@Operation(summary = "Enviar un reporte (solo ciudadanos)",
			description = "Sin incidentId crea una incidencia nueva; con él, el reporte se suma a esa incidencia, que tiene "
					+ "que estar abierta y a 200 m como máximo de la localización del reporte. Repetir la petición con el "
					+ "mismo id devuelve el reporte existente. El autor se toma del token, nunca del cuerpo.")
	@ApiResponses({
			@ApiResponse(responseCode = "201", description = "Reporte creado."),
			@ApiResponse(responseCode = "200", description = "El reporte ya existía: es un reintento.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ReportResponse.class))),
			@ApiResponse(responseCode = "400",
					description = "La solicitud contiene datos no válidos, o la incidencia está demasiado lejos.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = "Solo los ciudadanos pueden enviar reportes.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "La incidencia no existe.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "409",
					description = "La incidencia ya no está abierta, el ciudadano ya tiene un reporte en ella o el id es de otro ciudadano.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public ResponseEntity<ReportResponse> submit(@Valid @RequestBody SubmitReportRequest request,
			@AuthenticationPrincipal Jwt jwt) {
		Submission submission = this.reportService.submit(request, AuthTokens.subjectOf(jwt));
		ReportResponse report = submission.report();
		return submission.created()
				? ResponseEntity.created(URI.create("/api/reports/" + report.id())).body(report)
				: ResponseEntity.ok(report);
	}

	@GetMapping("/api/reports/mine")
	@Operation(summary = "Listar los reportes del ciudadano actual",
			description = "Del más reciente al más antiguo, con el estado de la incidencia de cada uno. "
					+ "El ciudadano se toma siempre del token.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Página de reportes del ciudadano."),
			@ApiResponse(responseCode = "400", description = "Página o tamaño no válidos.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = "Solo los ciudadanos pueden consultar sus reportes.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public CitizenReportPageResponse mine(
			@RequestParam(defaultValue = "0") @Min(value = 0, message = PAGE_MESSAGE) int page,
			@RequestParam(defaultValue = "20") @Min(value = 1, message = SIZE_MESSAGE)
			@Max(value = 50, message = SIZE_MESSAGE) int size,
			@AuthenticationPrincipal Jwt jwt) {
		return this.reportService.findMine(AuthTokens.subjectOf(jwt), page, size);
	}

	@GetMapping("/api/reports/{id}")
	@Operation(summary = "Consultar un reporte con sus fotografías",
			description = "Lo leen su autor, los operadores y el técnico asignado a su incidencia.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Reporte encontrado."),
			@ApiResponse(responseCode = "403", description = ApiErrorResponse.FORBIDDEN_MESSAGE,
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "El reporte no existe.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public ReportResponse findById(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
		return this.reportService.findById(id, AuthTokens.subjectOf(jwt));
	}

	@GetMapping("/api/incidents/{id}/reports")
	@Operation(summary = "Listar los reportes de una incidencia (operadores y su técnico asignado)",
			description = "Del más antiguo al más reciente, con su texto y sus fotografías. Usa nextCursor para avanzar.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Página de reportes con cursor de continuación."),
			@ApiResponse(responseCode = "400", description = "Tamaño o cursor no válidos.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = ApiErrorResponse.FORBIDDEN_MESSAGE,
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "La incidencia no existe.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public IncidentReportPageResponse ofIncident(
			@PathVariable UUID id,
			@RequestParam(required = false) String cursor,
			@RequestParam(defaultValue = "20") @Min(value = 1, message = SIZE_MESSAGE)
			@Max(value = 50, message = SIZE_MESSAGE) int size,
			@AuthenticationPrincipal Jwt jwt) {
		return this.reportService.findByIncident(id, cursor, size, AuthTokens.subjectOf(jwt));
	}

	@PostMapping("/api/reports/{id}/split")
	@Operation(summary = "Separar un reporte de su incidencia (solo operadores)",
			description = "Crea una incidencia en REPORTED con los datos, el reporte y sus fotografías. La incidencia original "
					+ "conserva los suyos.")
	@ApiResponses({
			@ApiResponse(responseCode = "201", description = "Incidencia creada con el reporte."),
			@ApiResponse(responseCode = "403", description = ApiErrorResponse.FORBIDDEN_MESSAGE,
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "El reporte no existe.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "409",
					description = "La incidencia no está abierta, solo tiene este reporte o el reporte acaba de salir de ella.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public ResponseEntity<IncidentResponse> split(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
		IncidentResponse created = this.groupingService.split(id, AuthTokens.subjectOf(jwt));
		return ResponseEntity.created(URI.create("/api/incidents/" + created.id())).body(created);
	}

	@PostMapping(path = "/api/reports/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@Operation(summary = "Adjuntar fotografías a un reporte (solo su autor)",
			description = "Hasta 3 fotografías por reporte (JPEG, PNG o WebP, máximo 5 MB cada una).")
	@ApiResponses({
			@ApiResponse(responseCode = "201", description = "Fotografías almacenadas."),
			@ApiResponse(responseCode = "400", description = "El tipo, tamaño o número de fotografías no es válido.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = "El reporte es de otro ciudadano.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "404", description = "El reporte no existe.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "503",
					description = "El servicio de fotografías no está disponible: no se ha guardado ninguna.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public ResponseEntity<List<IncidentPhotoResponse>> uploadPhotos(
			@PathVariable UUID id,
			@RequestParam(name = "photos", required = false) List<MultipartFile> photos,
			@AuthenticationPrincipal Jwt jwt) {
		return ResponseEntity.status(HttpStatus.CREATED)
			.body(this.photoService.uploadToReport(id, photos, AuthTokens.subjectOf(jwt)));
	}

}
