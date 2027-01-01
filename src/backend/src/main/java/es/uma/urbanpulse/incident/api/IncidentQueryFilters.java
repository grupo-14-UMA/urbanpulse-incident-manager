package es.uma.urbanpulse.incident.api;

import es.uma.urbanpulse.incident.IncidentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;

/** Filters shared by the incident list and map queries. */
@Schema(description = "Filtros opcionales de incidencias.")
public abstract class IncidentQueryFilters extends CommonIncidentFilters {

	private boolean uncategorized;
	private IncidentStatus status;

	@AssertTrue(message = "Elige categoría o incidencias sin categoría, no ambas opciones.")
	@Schema(hidden = true)
	public boolean isCategoryFilterValid() {
		return getCategoryId() == null || !uncategorized;
	}

	public boolean isUncategorized() { return uncategorized; }
	public void setUncategorized(boolean uncategorized) { this.uncategorized = uncategorized; }
	public IncidentStatus getStatus() { return status; }
	public void setStatus(IncidentStatus status) { this.status = status; }
}
