package es.uma.urbanpulse.dashboard;

import es.uma.urbanpulse.incident.api.CommonIncidentFilters;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Filtros opcionales de los indicadores.")
public class DashboardQueryParameters extends CommonIncidentFilters {
}
