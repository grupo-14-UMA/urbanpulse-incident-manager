package es.uma.urbanpulse.context.dataset;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class DatasetRepository {

	/** The whole document goes in one statement: PostGIS reads the geometries and the configuration picks the properties. */
	private static final String INSERT_FEATURES = """
			INSERT INTO dataset_feature (dataset_id, type, name, geom, attributes)
			SELECT d.id,
			       COALESCE(NULLIF(btrim(f -> 'properties' ->> d.type_property), ''), d.default_type),
			       COALESCE(NULLIF(btrim(regexp_replace(f -> 'properties' ->> d.name_property, '\\s+', ' ', 'g')), ''),
			                d.default_type),
			       ST_Force2D(ST_SetSRID(ST_GeomFromGeoJSON(f -> 'geometry'), 4326)),
			       COALESCE(jsonb_strip_nulls(NULLIF(f -> 'properties', 'null')), '{}')
			FROM dataset d, jsonb_array_elements(CAST(:document AS jsonb) -> 'features') f
			WHERE d.id = :id AND jsonb_typeof(f -> 'geometry') = 'object'
			""";

	private final JdbcClient jdbc;

	DatasetRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Dataset> findAll() {
		return this.jdbc.sql("SELECT id, name, url, refreshed_at, feature_count FROM dataset ORDER BY id")
			.query(Dataset.class)
			.list();
	}

	/** Compares days and not instants, so that a nightly reload is not skipped for finishing seconds later than the last. */
	List<Dataset> findDue(LocalDate today, String zone) {
		return this.jdbc.sql("""
				SELECT id, name, url, refreshed_at, feature_count FROM dataset
				WHERE refreshed_at IS NULL
				   OR (refreshed_at AT TIME ZONE :zone)::date + refresh_every_days <= :today
				ORDER BY id
				""")
			.param("zone", zone)
			.param("today", today)
			.query(Dataset.class)
			.list();
	}

	List<DatasetResponse> findAllWithStatus() {
		return this.jdbc.sql("""
				SELECT name, source, license, refresh_every_days, feature_count, refreshed_at, last_error, last_error_at
				FROM dataset ORDER BY id
				""")
			.query(DatasetResponse.class)
			.list();
	}

	/** Readers see the previous copy until the commit, and keep it if anything fails. */
	@Transactional
	public int replaceFeatures(int datasetId, String document, Instant now) {
		this.jdbc.sql("SELECT id FROM dataset WHERE id = :id FOR UPDATE").param("id", datasetId).query().singleValue();
		this.jdbc.sql("DELETE FROM dataset_feature WHERE dataset_id = :id").param("id", datasetId).update();
		int count = this.jdbc.sql(INSERT_FEATURES).param("id", datasetId).param("document", document).update();
		if (count == 0) {
			throw new DatasetRefreshException("El conjunto no contiene elementos con geometría.");
		}
		this.jdbc.sql("""
				UPDATE dataset
				SET refreshed_at = :now, feature_count = :count, last_error = NULL, last_error_at = NULL
				WHERE id = :id
				""")
			.param("now", utc(now))
			.param("count", count)
			.param("id", datasetId)
			.update();
		return count;
	}

	void recordError(int datasetId, String error, Instant now) {
		this.jdbc.sql("UPDATE dataset SET last_error = :error, last_error_at = :now WHERE id = :id")
			.param("error", error)
			.param("now", utc(now))
			.param("id", datasetId)
			.update();
	}

	private static OffsetDateTime utc(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
