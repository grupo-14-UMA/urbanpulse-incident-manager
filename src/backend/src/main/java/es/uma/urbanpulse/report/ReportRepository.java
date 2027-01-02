package es.uma.urbanpulse.report;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import es.uma.urbanpulse.incident.Incident;
import jakarta.persistence.LockModeType;

public interface ReportRepository extends JpaRepository<Report, UUID> {

	@Override
	@EntityGraph(attributePaths = { "incident", "category" })
	Optional<Report> findById(UUID id);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("SELECT report FROM Report report WHERE report.id = :id")
	Optional<Report> findByIdForUpdate(@Param("id") UUID id);

	/** Without loading the report, which another request can move until its incident is locked. */
	@Query("SELECT report.incident.id FROM Report report WHERE report.id = :id")
	Optional<UUID> findIncidentIdById(@Param("id") UUID id);

	/** The ids of every report of an incident, oldest first, served by idx_report_incident_created_at_id. */
	@Query("SELECT report.id FROM Report report WHERE report.incident.id = :incidentId "
			+ "ORDER BY report.createdAt, report.id")
	List<UUID> findIdsByIncident(@Param("incidentId") UUID incidentId);

	/** Moves every report of an incident to the one it is merged into. Loaded entities are detached: they are stale. */
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query("UPDATE Report report SET report.incident = :target, report.mergedFromIncidentId = :sourceId "
			+ "WHERE report.incident.id = :sourceId")
	void moveAll(@Param("sourceId") UUID sourceId, @Param("target") Incident target);

	/** Whether the citizen has a report in the incident, served by idx_report_reporter_incident. */
	boolean existsByReporter_IdAndIncident_Id(UUID reporterId, UUID incidentId);

	/** The citizen's reports in these incidents, oldest first: more than one in an incident only after a merge. */
	List<Report> findByReporter_IdAndIncident_IdInOrderByCreatedAtAscIdAsc(UUID reporterId,
			Collection<UUID> incidentIds);

	/** The citizen's reports, newest first, served by idx_report_reporter_created_at_id. */
	@EntityGraph(attributePaths = { "incident.category", "category" })
	Slice<Report> findByReporter_IdOrderByCreatedAtDescIdDesc(UUID reporterId, Pageable pageable);

	/** First page of the reports of an incident, served by idx_report_incident_created_at_id. */
	@EntityGraph(attributePaths = { "incident", "category" })
	List<Report> findByIncident_IdOrderByCreatedAtAscIdAsc(UUID incidentId, Limit limit);

	/** The reports of an incident after a position, served by the same index. */
	@EntityGraph(attributePaths = { "incident", "category" })
	@Query("""
			SELECT report FROM Report report
			WHERE report.incident.id = :incidentId AND (report.createdAt, report.id) > (:createdAt, :id)
			ORDER BY report.createdAt, report.id
			""")
	List<Report> findNextPage(@Param("incidentId") UUID incidentId, @Param("createdAt") Instant createdAt,
			@Param("id") UUID id, Limit limit);

}
