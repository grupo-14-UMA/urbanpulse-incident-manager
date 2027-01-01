package es.uma.urbanpulse.audit;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Repository
class AuditEventRepository {

	private final JdbcTemplate jdbc;
	private final ObjectMapper objectMapper;

	AuditEventRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
		this.jdbc = jdbc;
		this.objectMapper = objectMapper;
	}

	boolean insert(AuditEvent event, JsonNode before, JsonNode after) {
		int inserted = jdbc.update("""
				INSERT INTO audit_entry (id, event_id, type, incident_id, actor_id, actor_role, occurred_at, before, after)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb)
				ON CONFLICT (event_id, occurred_at) DO NOTHING
				""", UUID.randomUUID(), event.eventId(), event.type(), event.incidentId(),
				event.actor() == null ? null : event.actor().userId(),
				event.actor() == null ? null : event.actor().role(), Timestamp.from(event.occurredAt()),
				json(before), json(after));
		return inserted == 1;
	}

	List<AuditEntry> list(UUID incidentId, UUID actorId, String role, String type, Instant from, Instant to,
			Instant cursorAt, UUID cursorId, boolean ascending, int limit) {
		String direction = ascending ? "ASC" : "DESC";
		String comparison = ascending ? ">" : "<";
		String cursorSql = cursorAt == null ? "" : " AND (occurred_at, id) " + comparison + " (?, ?)";
		String sql = """
				SELECT id, event_id, type, incident_id, actor_id, actor_role, occurred_at, recorded_at,
				       before::text AS before_json, after::text AS after_json
				FROM audit_entry
				WHERE (CAST(? AS uuid) IS NULL OR incident_id = ?) AND (CAST(? AS uuid) IS NULL OR actor_id = ?)
				  AND (CAST(? AS varchar) IS NULL OR actor_role = ?) AND (CAST(? AS varchar) IS NULL OR type = ?)
				  AND (CAST(? AS timestamptz) IS NULL OR occurred_at >= ?)
				  AND (CAST(? AS timestamptz) IS NULL OR occurred_at < ?)
				""" + cursorSql + " ORDER BY occurred_at " + direction + ", id " + direction + " LIMIT ?";
		Object[] params = cursorAt == null
				? new Object[] { incidentId, incidentId, actorId, actorId, role, role, type, type,
						from == null ? null : Timestamp.from(from), from == null ? null : Timestamp.from(from),
						to == null ? null : Timestamp.from(to), to == null ? null : Timestamp.from(to), limit }
				: new Object[] { incidentId, incidentId, actorId, actorId, role, role, type, type,
						from == null ? null : Timestamp.from(from), from == null ? null : Timestamp.from(from),
						to == null ? null : Timestamp.from(to), to == null ? null : Timestamp.from(to),
						Timestamp.from(cursorAt), cursorId, limit };
		return jdbc.query(sql, (rs, row) -> new AuditEntry(rs.getObject("id", UUID.class),
				rs.getObject("event_id", UUID.class), rs.getString("type"), rs.getObject("incident_id", UUID.class),
				rs.getObject("actor_id", UUID.class), rs.getString("actor_role"), rs.getTimestamp("occurred_at").toInstant(),
				rs.getTimestamp("recorded_at").toInstant(), parse(rs.getString("before_json")),
				parse(rs.getString("after_json"))), params);
	}

	private String json(JsonNode node) {
		return node == null || node.isNull() ? null : node.toString();
	}

	private JsonNode parse(String json) {
		if (json == null) {
			return null;
		}
		try {
			return objectMapper.readTree(json);
		}
		catch (Exception exception) {
			throw new IllegalStateException("No se pudo leer el JSON persistido de auditoría.", exception);
		}
	}

}
