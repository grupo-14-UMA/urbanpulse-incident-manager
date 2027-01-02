package es.uma.urbanpulse.incident;

import java.util.List;

/**
 * Status of an incident. The database id matches the seeded {@code Status} table.
 *
 * <p>The transitions between statuses are enforced by {@link Incident}.</p>
 */
public enum IncidentStatus {

	REPORTED(1, "Registrada"),
	VALIDATED(2, "Validada"),
	REJECTED(3, "Rechazada"),
	ASSIGNED(4, "Asignada"),
	IN_PROGRESS(5, "En curso"),
	RESOLVED(6, "Resuelta"),
	/** Its reports are in another incident. No list, map or indicator includes it. */
	MERGED(7, "Fusionada");

	/** Statuses shown on the map: the incident is still open. */
	public static final List<IncidentStatus> ACTIVE = List.of(REPORTED, VALIDATED, ASSIGNED, IN_PROGRESS);

	/**
	 * Ids of {@link #ACTIVE} as SQL literals, for the queries served by the partial index
	 * {@code idx_incident_location_open_gist}. Must match both {@code ACTIVE} and the index predicate.
	 */
	static final String ACTIVE_IDS_SQL = "1, 2, 4, 5";

	private final int id;
	private final String label;

	IncidentStatus(int id, String label) {
		this.id = id;
		this.label = label;
	}

	public int getId() {
		return id;
	}

	/** Spanish label shown to users. */
	public String getLabel() {
		return label;
	}

	public static IncidentStatus fromId(int id) {
		for (IncidentStatus status : values()) {
			if (status.id == id) {
				return status;
			}
		}
		throw new IllegalArgumentException("Unknown incident status id: " + id);
	}

}
