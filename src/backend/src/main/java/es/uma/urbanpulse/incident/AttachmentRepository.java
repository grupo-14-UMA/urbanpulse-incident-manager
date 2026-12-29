package es.uma.urbanpulse.incident;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AttachmentRepository extends JpaRepository<Attachment, UUID> {

	/** The photos of the technician, at most 3. */
	List<Attachment> findByIncidentIdAndReportIsNullOrderByIdAsc(UUID incidentId);

	/** The first photos of the reports of an incident. */
	List<Attachment> findByIncidentIdAndReportIsNotNullOrderByIdAsc(UUID incidentId, Limit limit);

	/** The photos of the citizen's own reports and the ones of the technician. */
	@Query("""
			SELECT attachment FROM Attachment attachment
			LEFT JOIN attachment.report report
			WHERE attachment.incident.id = :incidentId AND (report IS NULL OR report.reporter.id = :reporterId)
			ORDER BY attachment.id
			""")
	List<Attachment> findVisibleToCitizen(@Param("incidentId") UUID incidentId, @Param("reporterId") UUID reporterId);

	List<Attachment> findByReportIdInOrderByIdAsc(Collection<UUID> reportIds);

	Optional<Attachment> findByIdAndIncidentId(UUID id, UUID incidentId);

	long countByIncidentIdAndReportIsNull(UUID incidentId);

	long countByReportId(UUID reportId);

}
