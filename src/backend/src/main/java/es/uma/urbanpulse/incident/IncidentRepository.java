package es.uma.urbanpulse.incident;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;

public interface IncidentRepository extends JpaRepository<Incident, UUID>, JpaSpecificationExecutor<Incident>,
		IncidentCursorRepository {

	@Override
	@EntityGraph(attributePaths = { "category", "assignee" })
	Optional<Incident> findById(UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT incident FROM Incident incident WHERE incident.id = :id")
	Optional<Incident> findByIdForUpdate(@Param("id") UUID id);

	/** Locks the incidents one by one in the order of their ids, so that two requests never wait for each other. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT incident FROM Incident incident WHERE incident.id IN :ids ORDER BY incident.id")
	List<Incident> findAllByIdForUpdate(@Param("ids") Collection<UUID> ids);

	/**
	 * Map query of the operator. ST_Intersects applies an indexable bounding-box prefilter, served by
	 * idx_incident_location_open_gist. That index is partial, so the open statuses are literals: with
	 * bind parameters a generic plan could not prove that the query matches the index predicate.
	 */
	@Query(value = """
			SELECT incident."id" AS "id",
				incident."title" AS "title",
				incident."description" AS "description",
				ST_Y(incident."location") AS "latitude",
				ST_X(incident."location") AS "longitude",
				category."id" AS "categoryId",
				category."name" AS "categoryName",
				incident."status_id" AS "statusId",
				incident."created_at" AS "createdAt",
				incident."priority" AS "priority",
				incident."report_count" AS "reportCount"
			FROM "Incident" incident
			LEFT JOIN "Category" category ON category."id" = incident."category_id"
			WHERE ST_Intersects(
				incident."location",
				ST_MakeEnvelope(:west, :south, :east, :north, 4326))
				AND incident."status_id" IN (""" + IncidentStatus.ACTIVE_IDS_SQL + """
				)
				AND (:statusId IS NULL OR incident."status_id" = :statusId)
				AND (:categoryId IS NULL OR incident."category_id" = :categoryId)
				AND (NOT :uncategorized OR incident."category_id" IS NULL)
				AND (:priority IS NULL OR incident."priority" = :priority)
				AND (CAST(:createdAfter AS timestamptz) IS NULL OR incident."created_at" >= :createdAfter)
				AND (CAST(:createdBefore AS timestamptz) IS NULL OR incident."created_at" < :createdBefore)
			LIMIT :fetchLimit
			""", nativeQuery = true)
	List<IncidentMapProjection> findWithinBounds(
			@Param("west") double west,
			@Param("south") double south,
			@Param("east") double east,
			@Param("north") double north,
			@Param("statusId") Integer statusId,
			@Param("categoryId") Integer categoryId,
			@Param("uncategorized") boolean uncategorized,
			@Param("priority") String priority,
			@Param("createdAfter") java.time.Instant createdAfter,
			@Param("createdBefore") java.time.Instant createdBefore,
			@Param("fetchLimit") int fetchLimit);

	/**
	 * Citizen map query: the incidents they have a report in, served by idx_report_reporter_incident, with the
	 * description of their own report instead of the one of the incident, which another citizen may have written.
	 */
	@Query(value = """
			SELECT incident."id" AS "id",
				incident."title" AS "title",
				(SELECT own."description" FROM "Report" own
					WHERE own."reporter_id" = :reporterId AND own."incident_id" = incident."id"
					ORDER BY own."created_at", own."id" LIMIT 1) AS "description",
				ST_Y(incident."location") AS "latitude",
				ST_X(incident."location") AS "longitude",
				category."id" AS "categoryId",
				category."name" AS "categoryName",
				incident."status_id" AS "statusId",
				incident."created_at" AS "createdAt",
				incident."priority" AS "priority",
				incident."report_count" AS "reportCount"
			FROM "Incident" incident
			LEFT JOIN "Category" category ON category."id" = incident."category_id"
			WHERE ST_Intersects(
				incident."location",
				ST_MakeEnvelope(:west, :south, :east, :north, 4326))
				AND incident."status_id" IN (""" + IncidentStatus.ACTIVE_IDS_SQL + """
				)
				AND incident."id" = ANY(ARRAY(SELECT own."incident_id" FROM "Report" own
					WHERE own."reporter_id" = :reporterId))
				AND (:statusId IS NULL OR incident."status_id" = :statusId)
				AND (:categoryId IS NULL OR incident."category_id" = :categoryId)
				AND (NOT :uncategorized OR incident."category_id" IS NULL)
				AND (:priority IS NULL OR incident."priority" = :priority)
				AND (CAST(:createdAfter AS timestamptz) IS NULL OR incident."created_at" >= :createdAfter)
				AND (CAST(:createdBefore AS timestamptz) IS NULL OR incident."created_at" < :createdBefore)
			LIMIT :fetchLimit
			""", nativeQuery = true)
	List<IncidentMapProjection> findWithinBoundsForReporter(
			@Param("west") double west,
			@Param("south") double south,
			@Param("east") double east,
			@Param("north") double north,
			@Param("reporterId") UUID reporterId,
			@Param("statusId") Integer statusId,
			@Param("categoryId") Integer categoryId,
			@Param("uncategorized") boolean uncategorized,
			@Param("priority") String priority,
			@Param("createdAfter") java.time.Instant createdAfter,
			@Param("createdBefore") java.time.Instant createdBefore,
			@Param("fetchLimit") int fetchLimit);

	/** Technician map query; the assignee predicate is applied in SQL before the result limit. */
	@Query(value = """
			SELECT incident."id" AS "id",
				incident."title" AS "title",
				incident."description" AS "description",
				ST_Y(incident."location") AS "latitude",
				ST_X(incident."location") AS "longitude",
				category."id" AS "categoryId",
				category."name" AS "categoryName",
				incident."status_id" AS "statusId",
				incident."created_at" AS "createdAt",
				incident."priority" AS "priority",
				incident."report_count" AS "reportCount"
			FROM "Incident" incident
			LEFT JOIN "Category" category ON category."id" = incident."category_id"
			WHERE ST_Intersects(
				incident."location",
				ST_MakeEnvelope(:west, :south, :east, :north, 4326))
				AND incident."status_id" IN (""" + IncidentStatus.ACTIVE_IDS_SQL + """
				)
				AND incident."assignee_id" = :assigneeId
				AND (:statusId IS NULL OR incident."status_id" = :statusId)
				AND (:categoryId IS NULL OR incident."category_id" = :categoryId)
				AND (NOT :uncategorized OR incident."category_id" IS NULL)
				AND (:priority IS NULL OR incident."priority" = :priority)
				AND (CAST(:createdAfter AS timestamptz) IS NULL OR incident."created_at" >= :createdAfter)
				AND (CAST(:createdBefore AS timestamptz) IS NULL OR incident."created_at" < :createdBefore)
			LIMIT :fetchLimit
			""", nativeQuery = true)
	List<IncidentMapProjection> findWithinBoundsForAssignee(
			@Param("west") double west,
			@Param("south") double south,
			@Param("east") double east,
			@Param("north") double north,
			@Param("assigneeId") UUID assigneeId,
			@Param("statusId") Integer statusId,
			@Param("categoryId") Integer categoryId,
			@Param("uncategorized") boolean uncategorized,
			@Param("priority") String priority,
			@Param("createdAfter") java.time.Instant createdAfter,
			@Param("createdBefore") java.time.Instant createdBefore,
			@Param("fetchLimit") int fetchLimit);

	@EntityGraph(attributePaths = { "category", "assignee" })
	Slice<Incident> findByAssignee_IdAndStatusInOrderByCreatedAtDescIdDesc(
			UUID assigneeId, List<IncidentStatus> statuses, Pageable pageable);

	/** Changes the count, with the row locked. It does not change the version of the incident. */
	@Modifying
	@Query("UPDATE Incident incident SET incident.reportCount = incident.reportCount + :reports WHERE incident.id = :id")
	void addToReportCount(@Param("id") UUID id, @Param("reports") int reports);

	/** Whether the incident is at most this far from the point, measured like {@link #findNearby}. */
	@Query(value = """
			SELECT ST_DWithin(CAST("location" AS geography),
				CAST(ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326) AS geography), :radiusMetres)
			FROM "Incident" WHERE "id" = :id
			""", nativeQuery = true)
	boolean isWithin(@Param("id") UUID id, @Param("longitude") double longitude, @Param("latitude") double latitude,
			@Param("radiusMetres") int radiusMetres);

	/**
	 * Open incidents around a point, nearest first. The rectangle has to contain the whole circle: it is the
	 * prefilter served by the partial idx_incident_location_open_gist, and the distance in metres decides.
	 */
	@Query(value = """
			SELECT nearby.*, category."id" AS "categoryId", category."name" AS "categoryName",
				EXISTS (SELECT 1 FROM "Report" own
					WHERE own."reporter_id" = :callerId AND own."incident_id" = nearby."id") AS "reportedByMe"
			FROM (
				SELECT incident."id" AS "id",
					incident."title" AS "title",
					incident."category_id" AS "category_id",
					incident."status_id" AS "statusId",
					incident."report_count" AS "reportCount",
					ST_Y(incident."location") AS "latitude",
					ST_X(incident."location") AS "longitude",
					ST_Distance(CAST(incident."location" AS geography),
						CAST(ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326) AS geography)) AS "distance"
				FROM "Incident" incident
				WHERE ST_Intersects(incident."location", ST_MakeEnvelope(:west, :south, :east, :north, 4326))
					AND incident."status_id" IN (""" + IncidentStatus.ACTIVE_IDS_SQL + """
					)
					AND ST_DWithin(CAST(incident."location" AS geography),
						CAST(ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326) AS geography), :radiusMetres)
				ORDER BY "distance", incident."id"
				LIMIT :fetchLimit
			) nearby
			LEFT JOIN "Category" category ON category."id" = nearby."category_id"
			ORDER BY nearby."distance", nearby."id"
			""", nativeQuery = true)
	List<NearbyIncidentProjection> findNearby(
			@Param("longitude") double longitude,
			@Param("latitude") double latitude,
			@Param("radiusMetres") int radiusMetres,
			@Param("west") double west,
			@Param("south") double south,
			@Param("east") double east,
			@Param("north") double north,
			@Param("callerId") UUID callerId,
			@Param("fetchLimit") int fetchLimit);
}
