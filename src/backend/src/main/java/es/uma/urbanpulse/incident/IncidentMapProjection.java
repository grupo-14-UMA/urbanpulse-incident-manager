package es.uma.urbanpulse.incident;

import java.time.Instant;
import java.util.UUID;

/** Scalar fields needed to render a map marker, including its category in the same query. */
public interface IncidentMapProjection {

	UUID getId();

	String getTitle();

	String getDescription();

	Double getLatitude();

	Double getLongitude();

	Integer getCategoryId();

	String getCategoryName();

	Integer getStatusId();

	Instant getCreatedAt();

	String getPriority();

	Integer getReportCount();
}
