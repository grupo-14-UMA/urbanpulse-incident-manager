package es.uma.urbanpulse.outbox;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import es.uma.urbanpulse.user.Role;

/** The events waiting to be published, and the ones published recently. */
@Repository
class OutboxRepository {

	private final JdbcClient jdbc;

	OutboxRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void add(OutboxEvent event) {
		this.jdbc.sql("""
				INSERT INTO "OutboxEvent" ("id", "type", "version", "occurred_at", "incident_id", "request_id",
				    "actor_id", "actor_role", "payload")
				VALUES (:id, :type, :version, :occurredAt, :incidentId, :requestId, :actorId, :actorRole,
				    CAST(:payload AS jsonb))
				""")
				.param("id", event.eventId())
				.param("type", event.type())
				.param("version", event.version())
				.param("occurredAt", event.occurredAt().atOffset(ZoneOffset.UTC))
				.param("incidentId", event.incidentId())
				.param("requestId", event.requestId())
				.param("actorId", event.actor().userId())
				.param("actorRole", event.actor().role().name())
				.param("payload", event.payload())
				.update();
	}

	/**
	 * The oldest pending events, or the oldest ones after the given event if it is not null. The id orders the ones of
	 * the same instant, because it is a UUIDv7.
	 */
	List<OutboxEvent> findPending(OutboxEvent after, int limit) {
		Instant afterInstant = after == null ? Instant.EPOCH : after.occurredAt();
		UUID afterId = after == null ? new UUID(0, 0) : after.eventId();
		return this.jdbc.sql("""
				SELECT "id", "type", "version", "occurred_at", "incident_id", "request_id", "actor_id", "actor_role",
				    "payload"
				FROM "OutboxEvent"
				WHERE "published_at" IS NULL AND ("occurred_at", "id") > (:afterInstant, :afterId)
				ORDER BY "occurred_at", "id"
				LIMIT :limit
				""")
				.param("afterInstant", afterInstant.atOffset(ZoneOffset.UTC))
				.param("afterId", afterId)
				.param("limit", limit)
				.query(OutboxRepository::toEvent)
				.list();
	}

	void markPublished(List<UUID> ids) {
		this.jdbc.sql("UPDATE \"OutboxEvent\" SET \"published_at\" = now() WHERE \"id\" = ANY(:ids)")
				.param("ids", ids.toArray(UUID[]::new))
				.update();
	}

	long countPending() {
		return this.jdbc.sql("SELECT count(*) FROM \"OutboxEvent\" WHERE \"published_at\" IS NULL")
				.query(Long.class)
				.single();
	}

	/** Never deletes a pending event, however old it is. */
	int deletePublishedBefore(Duration age) {
		return this.jdbc.sql("""
				DELETE FROM "OutboxEvent" WHERE "published_at" < now() - make_interval(secs => :seconds)
				""")
				.param("seconds", age.toSeconds())
				.update();
	}

	private static OutboxEvent toEvent(ResultSet row, int rowNumber) throws SQLException {
		return new OutboxEvent(
				row.getObject("id", UUID.class),
				row.getString("type"),
				row.getInt("version"),
				row.getObject("occurred_at", OffsetDateTime.class).toInstant(),
				row.getObject("incident_id", UUID.class),
				row.getString("request_id"),
				new OutboxEvent.Actor(row.getObject("actor_id", UUID.class), Role.valueOf(row.getString("actor_role"))),
				row.getString("payload"));
	}

}
