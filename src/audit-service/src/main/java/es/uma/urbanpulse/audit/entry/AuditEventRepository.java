package es.uma.urbanpulse.audit.entry;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Repository
public class AuditEventRepository {

	private final JdbcTemplate jdbc;
	private final ObjectMapper objectMapper;

	AuditEventRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
		this.jdbc = jdbc;
		this.objectMapper = objectMapper;
	}

	public boolean insert(AuditEvent event, JsonNode before, JsonNode after) {
		int inserted = jdbc.update("""
				INSERT INTO audit_entry (id, event_id, type, incident_id, actor_id, actor_role, occurred_at, before, after)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb)
				ON CONFLICT (event_id, occurred_at) DO NOTHING
				""", event.eventId(), event.eventId(), event.type(), event.incidentId(),
				event.actor() == null ? null : event.actor().userId(),
				event.actor() == null ? null : event.actor().role(), Timestamp.from(event.occurredAt()),
				json(before), json(after));
		return inserted == 1;
	}

	List<AuditEntry> list(AuditFilter filter, AuditCursor cursor, boolean ascending, int limit) {
		String direction = ascending ? "ASC" : "DESC";
		String comparison = ascending ? ">" : "<";
		StringBuilder sql = new StringBuilder("""
				SELECT id, event_id, type, incident_id, actor_id, actor_role, occurred_at, recorded_at,
				       before::text AS before_json, after::text AS after_json
				FROM audit_entry
				WHERE true
				""");
		List<Object> params = new ArrayList<>();
		appendFilter(sql, params, "incident_id", filter.incidentId());
		appendFilter(sql, params, "actor_id", filter.actorId());
		appendFilter(sql, params, "actor_role", filter.role());
		appendFilter(sql, params, "type", filter.type());
		if (filter.from() != null) {
			sql.append(" AND occurred_at >= ?");
			params.add(Timestamp.from(filter.from()));
		}
		if (filter.to() != null) {
			sql.append(" AND occurred_at < ?");
			params.add(Timestamp.from(filter.to()));
		}
		if (cursor != null) {
			sql.append(" AND (occurred_at, id) ").append(comparison).append(" (?, ?)");
			params.add(Timestamp.from(cursor.occurredAt()));
			params.add(cursor.id());
		}
		sql.append(" ORDER BY occurred_at ").append(direction).append(", id ").append(direction).append(" LIMIT ?");
		params.add(limit);
		return jdbc.query(sql.toString(), (rs, row) -> new AuditEntry(rs.getObject("id", UUID.class),
				rs.getObject("event_id", UUID.class), rs.getString("type"), rs.getObject("incident_id", UUID.class),
				rs.getObject("actor_id", UUID.class), rs.getString("actor_role"), rs.getTimestamp("occurred_at").toInstant(),
				rs.getTimestamp("recorded_at").toInstant(), parse(rs.getString("before_json")),
				parse(rs.getString("after_json"))), params.toArray());
	}

	private static void appendFilter(StringBuilder sql, List<Object> params, String column, Object value) {
		if (value != null) {
			sql.append(" AND ").append(column).append(" = ?");
			params.add(value);
		}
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
