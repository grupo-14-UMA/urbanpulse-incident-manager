package es.uma.urbanpulse.context.incident;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
class IncidentContextRepository {

	private static final int MAX_PER_DATASET = 5;

	/** The cast to geography matches the expression of the GiST index. */
	private static final String INSERT_SNAPSHOT = """
			INSERT INTO incident_context (incident_id, status, latitude, longitude, nearby, computed_at)
			SELECT :incidentId, 'PARTIAL', :latitude, :longitude,
			       COALESCE(jsonb_agg(jsonb_build_object('dataset', d.name, 'type', n.type, 'name', n.name,
			                                             'distanceMeters', round(n.distance)::int)
			                          ORDER BY n.distance, n.id), '[]'),
			       :computedAt
			FROM dataset d
			CROSS JOIN LATERAL (
				SELECT f.id, f.type, f.name, ST_Distance(f.geom::geography, p.point) AS distance
				FROM dataset_feature f,
				     (SELECT ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography AS point) p
				WHERE f.dataset_id = d.id AND ST_DWithin(f.geom::geography, p.point, :radius)
				ORDER BY distance, f.id
				LIMIT :limit
			) n
			ON CONFLICT (incident_id) DO NOTHING
			""";

	private final JdbcClient jdbc;
	private final ObjectMapper json;

	IncidentContextRepository(JdbcClient jdbc, ObjectMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** Returns false if the event was already processed. */
	boolean markProcessed(UUID eventId, Instant now) {
		return this.jdbc.sql("""
				INSERT INTO processed_event (event_id, processed_at) VALUES (:id, :now) ON CONFLICT DO NOTHING
				""")
			.param("id", eventId)
			.param("now", utc(now))
			.update() == 1;
	}

	int deleteProcessedBefore(Instant limit) {
		return this.jdbc.sql("DELETE FROM processed_event WHERE processed_at < :limit")
			.param("limit", utc(limit))
			.update();
	}

	/** Stores the elements around the point. Returns false if the incident already has a context. */
	boolean insertSnapshot(UUID incidentId, double latitude, double longitude, int radiusMeters, Instant now) {
		return this.jdbc.sql(INSERT_SNAPSHOT)
			.param("incidentId", incidentId)
			.param("latitude", latitude)
			.param("longitude", longitude)
			.param("radius", radiusMeters)
			.param("limit", MAX_PER_DATASET)
			.param("computedAt", utc(now))
			.update() == 1;
	}

	Optional<IncidentContextResponse> find(UUID incidentId) {
		return this.jdbc.sql("SELECT status, nearby, computed_at FROM incident_context WHERE incident_id = :id")
			.param("id", incidentId)
			.query((row, number) -> toResponse(row))
			.optional();
	}

	private IncidentContextResponse toResponse(ResultSet row) throws SQLException {
		List<NearbyElement> nearby = this.json.readValue(row.getString("nearby"), new TypeReference<>() {
		});
		return new IncidentContextResponse(ContextStatus.valueOf(row.getString("status")), null, nearby, attribution(),
				row.getObject("computed_at", OffsetDateTime.class).toInstant());
	}

	private List<String> attribution() {
		return this.jdbc.sql("SELECT DISTINCT source || ' (' || license || ')' AS citation FROM dataset ORDER BY citation")
			.query(String.class)
			.list();
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
