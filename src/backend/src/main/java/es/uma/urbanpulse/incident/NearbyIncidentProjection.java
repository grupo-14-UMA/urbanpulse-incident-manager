package es.uma.urbanpulse.incident;

import java.util.UUID;

/** What a citizen sees of an open incident near the point of their report. */
public interface NearbyIncidentProjection {

	UUID getId();

	String getTitle();

	Integer getCategoryId();

	String getCategoryName();

	Integer getStatusId();

	Integer getReportCount();

	Double getLatitude();

	Double getLongitude();

	Boolean getReportedByMe();
}
