package es.uma.urbanpulse.incident;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StatusChangeRepository extends JpaRepository<StatusChange, UUID> {

	/** The complete history of one incident, oldest first. Served by idx_status_change_incident_id_changed_at. */
	@EntityGraph(attributePaths = "changedBy")
	List<StatusChange> findByIncidentIdOrderByChangedAtAscIdAsc(UUID incidentId);

}
