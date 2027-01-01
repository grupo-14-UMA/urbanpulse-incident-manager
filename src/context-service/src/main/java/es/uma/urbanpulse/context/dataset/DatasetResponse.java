package es.uma.urbanpulse.context.dataset;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Conjunto de datos abiertos y estado de su última recarga.")
public record DatasetResponse(
		String name,
		String source,
		String license,
		int refreshEveryDays,
		int featureCount,
		@Schema(description = "Última recarga correcta. Nulo si nunca se ha cargado.", nullable = true)
		Instant refreshedAt,
		@Schema(description = "Error de la última recarga. Nulo si fue correcta.", nullable = true)
		String lastError,
		@Schema(nullable = true) Instant lastErrorAt) {
}
