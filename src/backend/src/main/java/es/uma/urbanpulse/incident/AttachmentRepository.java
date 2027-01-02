package es.uma.urbanpulse.incident;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AttachmentRepository extends JpaRepository<Attachment, UUID> {

	/** The photos of the technician, at most 3, served by idx_attachment_technician_incident_id_id. */
	List<Attachment> findByIncidentIdAndReportIsNullOrderByIdAsc(UUID incidentId);

	/** The first photos of the reports of an incident. */
	List<Attachment> findByIncidentIdAndReportIsNotNullOrderByIdAsc(UUID incidentId, Limit limit);

	/**
	 * The photos of the citizen's own reports in an incident. It starts from their reports, so it does not read the
	 * photos of the other ones.
	 */
	@Query("""
			SELECT attachment FROM Attachment attachment
			JOIN attachment.report report
			WHERE report.reporter.id = :reporterId AND report.incident.id = :incidentId
			ORDER BY attachment.id
			""")
	List<Attachment> findByReporterInIncident(@Param("reporterId") UUID reporterId,
			@Param("incidentId") UUID incidentId);

	List<Attachment> findByReportIdInOrderByIdAsc(Collection<UUID> reportIds);

	Optional<Attachment> findByIdAndIncidentId(UUID id, UUID incidentId);

	/**
	 * Moves the photos of an incident to the one it is merged into. All of them are from reports: an incident that
	 * had a technician cannot be merged.
	 */
	@Modifying
	@Query("UPDATE Attachment attachment SET attachment.incident = :target WHERE attachment.incident.id = :sourceId")
	void moveAll(@Param("sourceId") UUID sourceId, @Param("target") Incident target);

	/** Moves the photos of a report to the incident created with it, served by idx_attachment_report_id_id. */
	@Modifying
	@Query("UPDATE Attachment attachment SET attachment.incident = :target WHERE attachment.report.id = :reportId")
	void moveOfReport(@Param("reportId") UUID reportId, @Param("target") Incident target);

	long countByIncidentIdAndReportIsNull(UUID incidentId);

	long countByReportId(UUID reportId);

}
