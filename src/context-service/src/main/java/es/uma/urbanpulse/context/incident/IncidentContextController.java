package es.uma.urbanpulse.context.incident;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/context/incidents")
@Tag(name = "Contexto de incidencias")
class IncidentContextController {

	private final IncidentContextService contexts;

	IncidentContextController(IncidentContextService contexts) {
		this.contexts = contexts;
	}

	@GetMapping("/{incidentId}")
	@Operation(summary = "Devuelve el contexto de una incidencia",
			description = "Solo para Operador, Técnico y Administrador. Responde 404 mientras no se ha calculado, "
					+ "y con el estado PENDING mientras se pide el tiempo.")
	IncidentContextResponse find(@PathVariable UUID incidentId) {
		return this.contexts.find(incidentId);
	}

}
