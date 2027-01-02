package es.uma.urbanpulse.audit.entry;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import es.uma.urbanpulse.audit.entry.AuditIndicators.AverageTime;

/** Aggregates the entries of a period that includes its start and not its end. */
@Repository
class AuditIndicatorsRepository {

	static final String CHANGE_COUNTS = """
			SELECT (occurred_at AT TIME ZONE 'Europe/Madrid')::date AS day, actor_role, type, count(*) AS total
			FROM audit_entry
			WHERE occurred_at >= :start AND occurred_at < :end
			GROUP BY day, actor_role, type
			""";

	/**
	 * Pairs each status with the previous one of its incident. The pair only counts if that is the status the change
	 * came from: a missing event would otherwise join two statuses that are not consecutive.
	 */
	static final String AVERAGE_TIMES = """
			WITH reached AS (
			    SELECT incident_id, occurred_at, id, before ->> 'status' AS came_from,
			        CASE type WHEN 'ReportSubmitted' THEN 'REPORTED' ELSE after ->> 'status' END AS status
			    FROM audit_entry
			    WHERE type IN ('ReportSubmitted', 'IncidentStatusChanged')
			        AND occurred_at >= :start AND occurred_at < :end
			        AND (type = 'IncidentStatusChanged' OR after ->> 'newIncident' = 'true')
			), paired AS (
			    SELECT came_from, status, occurred_at,
			        lag(status) OVER incident AS previous_status,
			        lag(occurred_at) OVER incident AS previous_at
			    FROM reached
			    WINDOW incident AS (PARTITION BY incident_id ORDER BY occurred_at, id)
			)
			SELECT came_from, status, count(*) AS total,
			    round(extract(epoch FROM avg(occurred_at - previous_at)) / 3600, 2)::float8 AS hours
			FROM paired
			WHERE previous_status = came_from
			GROUP BY came_from, status
			ORDER BY total DESC, came_from, status
			""";

	private final JdbcClient jdbc;

	AuditIndicatorsRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<ChangeCount> countChanges(Instant start, Instant end) {
		return jdbc.sql(CHANGE_COUNTS)
				.param("start", Timestamp.from(start))
				.param("end", Timestamp.from(end))
				.query((row, number) -> new ChangeCount(row.getObject("day", LocalDate.class),
						row.getString("actor_role"), row.getString("type"), row.getLong("total")))
				.list();
	}

	List<AverageTime> averageTimes(Instant start, Instant end) {
		return jdbc.sql(AVERAGE_TIMES)
				.param("start", Timestamp.from(start))
				.param("end", Timestamp.from(end))
				.query((row, number) -> new AverageTime(row.getString("came_from"), row.getString("status"),
						row.getLong("total"), row.getDouble("hours")))
				.list();
	}

	/** The role is null when no user made the change. */
	record ChangeCount(LocalDate day, String role, String type, long count) {
	}

}
