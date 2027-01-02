package es.uma.urbanpulse.report;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.incident.AttachmentRepository;
import es.uma.urbanpulse.incident.Incident;
import es.uma.urbanpulse.incident.IncidentRepository;
import es.uma.urbanpulse.incident.IncidentService;
import es.uma.urbanpulse.incident.api.IncidentNotFoundException;
import es.uma.urbanpulse.incident.api.IncidentResponse;
import es.uma.urbanpulse.observability.BusinessMetrics;
import es.uma.urbanpulse.outbox.Outbox;
import es.uma.urbanpulse.report.api.ReportNotFoundException;

/**
 * Corrects which incident each report is in (ADR-0025). Every operation locks the incidents first, by id, then
 * changes the reports and then their photos: with the same order everywhere, no two requests wait for each other.
 */
@Service
public class ReportGroupingService {

	private static final Logger log = LoggerFactory.getLogger(ReportGroupingService.class);

	private final ReportRepository reportRepository;
	private final IncidentService incidentService;
	private final IncidentRepository incidentRepository;
	private final AttachmentRepository attachmentRepository;
	private final Outbox outbox;
	private final BusinessMetrics businessMetrics;

	public ReportGroupingService(
			ReportRepository reportRepository,
			IncidentService incidentService,
			IncidentRepository incidentRepository,
			AttachmentRepository attachmentRepository,
			Outbox outbox,
			BusinessMetrics businessMetrics) {
		this.reportRepository = reportRepository;
		this.incidentService = incidentService;
		this.incidentRepository = incidentRepository;
		this.attachmentRepository = attachmentRepository;
		this.outbox = outbox;
		this.businessMetrics = businessMetrics;
	}

	/** Moves every report of the source to the target and closes the source. Returns the target. */
	@Transactional
	public IncidentResponse merge(UUID targetId, UUID sourceId, TokenSubject caller) {
		Map<UUID, Incident> locked = this.incidentRepository.findAllByIdForUpdate(List.of(targetId, sourceId))
			.stream().collect(Collectors.toMap(Incident::getId, Function.identity()));
		Incident target = requireFound(locked, targetId);
		Incident source = requireFound(locked, sourceId);
		if (targetId.equals(sourceId)) {
			throw GroupingConflictException.sameIncident(targetId);
		}
		this.incidentService.closeAsMerged(source, target, caller);

		List<UUID> movedReportIds = this.reportRepository.findIdsByIncident(sourceId);
		this.incidentRepository.addToReportCount(sourceId, -movedReportIds.size());
		this.incidentRepository.addToReportCount(targetId, movedReportIds.size());
		this.reportRepository.moveAll(sourceId, target);
		this.attachmentRepository.moveAll(sourceId, target);
		this.outbox.recordEvent("IncidentsMerged", targetId, caller,
				new IncidentsMerged(sourceId, targetId, movedReportIds));

		this.businessMetrics.incidentsMerged();
		log.atInfo().setMessage("Incidents merged")
				.addKeyValue("sourceIncidentId", sourceId)
				.addKeyValue("targetIncidentId", targetId)
				.addKeyValue("count", movedReportIds.size())
				.addKeyValue("userId", caller.userId())
				.log();
		return this.incidentService.findById(targetId, caller);
	}

	/** Creates an incident with a report and its photos, which leave the one they were in. Returns the new one. */
	@Transactional
	public IncidentResponse split(UUID reportId, TokenSubject caller) {
		UUID originalId = this.reportRepository.findIncidentIdById(reportId)
			.orElseThrow(() -> new ReportNotFoundException(reportId));
		Incident original = this.incidentRepository.findByIdForUpdate(originalId)
			.orElseThrow(() -> new IncidentNotFoundException(originalId));
		original.requireOpen();
		Report report = this.reportRepository.findByIdForUpdate(reportId)
			.orElseThrow(() -> new ReportNotFoundException(reportId));
		// Another split may have moved it while this one waited for the incident.
		if (!report.getIncident().getId().equals(originalId)) {
			throw GroupingConflictException.alreadyMoved(originalId);
		}
		if (original.getReportCount() == 1) {
			throw GroupingConflictException.onlyReport(originalId);
		}

		Incident created = this.incidentService.registerSplit(report, caller);
		UUID newId = created.getId();
		this.incidentRepository.addToReportCount(originalId, -1);
		report.splitInto(created);
		this.reportRepository.saveAndFlush(report);
		this.attachmentRepository.moveOfReport(reportId, created);
		this.outbox.recordEvent("ReportSplit", originalId, caller, new ReportSplit(reportId, originalId, newId,
				report.getLocation().getY(), report.getLocation().getX()));

		this.businessMetrics.reportSplit();
		log.atInfo().setMessage("Report split")
				.addKeyValue("reportId", reportId)
				.addKeyValue("fromIncidentId", originalId)
				.addKeyValue("newIncidentId", newId)
				.addKeyValue("userId", caller.userId())
				.log();
		return this.incidentService.findById(newId, caller);
	}

	private static Incident requireFound(Map<UUID, Incident> incidents, UUID id) {
		Incident incident = incidents.get(id);
		if (incident == null) {
			throw new IncidentNotFoundException(id);
		}
		return incident;
	}

}
