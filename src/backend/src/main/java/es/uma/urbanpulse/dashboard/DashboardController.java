package es.uma.urbanpulse.dashboard;

import org.springdoc.core.annotations.ParameterObject;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import es.uma.urbanpulse.api.ApiErrorResponse;
import es.uma.urbanpulse.auth.AuthTokens;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/dashboard")
@Tag(name = "Dashboard", description = "Indicadores del dashboard operativo.")
public class DashboardController {

	private final DashboardService dashboardService;

	public DashboardController(DashboardService dashboardService) {
		this.dashboardService = dashboardService;
	}

	@GetMapping("/indicators")
	@Operation(summary = "Consultar los indicadores (solo operadores y técnicos)",
			description = "El operador obtiene las cifras de todas las incidencias y el técnico, las de las que tiene "
					+ "asignadas. Las fechas filtran por el registro, salvo en resolvedInPeriod y avgResolutionHours, "
					+ "que usan la resolución. Las cifras pueden tener hasta 60 segundos; refreshedAt indica cuándo "
					+ "se calcularon.")
	@ApiResponses({
			@ApiResponse(responseCode = "200", description = "Indicadores de las incidencias filtradas."),
			@ApiResponse(responseCode = "400", description = "Los filtros no son válidos.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class))),
			@ApiResponse(responseCode = "403", description = "El rol no permite consultar los indicadores.",
					content = @Content(mediaType = "application/json",
							schema = @Schema(implementation = ApiErrorResponse.class)))
	})
	public DashboardIndicators indicators(
			@Valid @ParameterObject @ModelAttribute DashboardQueryParameters query,
			@AuthenticationPrincipal Jwt jwt) {
		return dashboardService.findIndicators(query, AuthTokens.subjectOf(jwt));
	}

}
