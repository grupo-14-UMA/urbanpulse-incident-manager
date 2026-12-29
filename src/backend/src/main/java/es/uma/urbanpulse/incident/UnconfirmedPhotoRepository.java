package es.uma.urbanpulse.incident;

import java.time.Duration;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The photos that may be in the storage without an {@link Attachment}. */
@Repository
class UnconfirmedPhotoRepository {

	private final JdbcClient jdbc;

	UnconfirmedPhotoRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Must be committed before sending the photos, so that they are known even if the backend stops. */
	void add(List<String> storageKeys, Duration gracePeriod) {
		this.jdbc.sql("""
				INSERT INTO "UnconfirmedPhoto" ("storage_key", "delete_after")
				SELECT unnest(:keys), now() + make_interval(secs => :seconds)
				""")
				.param("keys", storageKeys.toArray(String[]::new))
				.param("seconds", gracePeriod.toSeconds())
				.update();
	}

	void remove(List<String> storageKeys) {
		this.jdbc.sql("DELETE FROM \"UnconfirmedPhoto\" WHERE \"storage_key\" = ANY(:keys)")
				.param("keys", storageKeys.toArray(String[]::new))
				.update();
	}

	/**
	 * Removes the rows in the transaction that saves the attachments.
	 *
	 * @return false if the deletion of any of the photos has already started
	 */
	boolean confirm(List<String> storageKeys) {
		return this.jdbc.sql("""
				DELETE FROM "UnconfirmedPhoto" WHERE "storage_key" = ANY(:keys) AND "attempts" = 0
				""")
				.param("keys", storageKeys.toArray(String[]::new))
				.update() == storageKeys.size();
	}

	/**
	 * Takes the oldest due photos. Each one is due again later, after a wait that doubles up to about an hour, so a
	 * deletion that fails or is cut short is repeated. Two instances never take the same photo at once.
	 */
	List<String> claimDue(int limit) {
		return this.jdbc.sql("""
				UPDATE "UnconfirmedPhoto"
				SET "attempts" = "attempts" + 1,
				    "delete_after" = now() + interval '2 minutes' * power(2, least("attempts", 5))
				WHERE "storage_key" IN (
				    SELECT "storage_key" FROM "UnconfirmedPhoto"
				    WHERE "delete_after" <= now()
				    ORDER BY "delete_after"
				    LIMIT :limit
				    FOR UPDATE SKIP LOCKED)
				RETURNING "storage_key"
				""")
				.param("limit", limit)
				.query(String.class)
				.list();
	}

}
