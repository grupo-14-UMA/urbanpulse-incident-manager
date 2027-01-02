package es.uma.urbanpulse.incident;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.locationtech.jts.geom.Point;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;

import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.category.Category;
import es.uma.urbanpulse.observability.BusinessMetrics;
import es.uma.urbanpulse.outbox.Outbox;
import es.uma.urbanpulse.report.Report;
import es.uma.urbanpulse.report.ReportRepository;
import es.uma.urbanpulse.incident.api.AssignIncidentRequest;
import es.uma.urbanpulse.incident.api.AssignedIncidentPageResponse;
import es.uma.urbanpulse.incident.api.CitizenIncidentPageResponse;
import es.uma.urbanpulse.incident.api.ChangePriorityRequest;
import es.uma.urbanpulse.incident.api.IncidentAccessDeniedException;
import es.uma.urbanpulse.incident.api.IncidentBounds;
import es.uma.urbanpulse.incident.api.IncidentCursor;
import es.uma.urbanpulse.incident.api.IncidentMapResponse;
import es.uma.urbanpulse.incident.api.IncidentMapQueryParameters;
import es.uma.urbanpulse.incident.api.IncidentNotFoundException;
import es.uma.urbanpulse.incident.api.IncidentPageResponse;
import es.uma.urbanpulse.incident.api.IncidentPhotoResponse;
import es.uma.urbanpulse.incident.api.IncidentQueryParameters;
import es.uma.urbanpulse.incident.api.IncidentQueryFilters;
import es.uma.urbanpulse.incident.api.IncidentResponse;
import es.uma.urbanpulse.incident.api.InvalidIncidentRequestException;
import es.uma.urbanpulse.incident.api.NearbyIncidentResponse;
import es.uma.urbanpulse.incident.api.RejectIncidentRequest;
import es.uma.urbanpulse.incident.api.ResolveIncidentRequest;
import es.uma.urbanpulse.incident.api.StatusChangeResponse;
import es.uma.urbanpulse.incident.api.ValidateIncidentRequest;
import es.uma.urbanpulse.user.Role;
import es.uma.urbanpulse.user.TechnicianResponse;
import es.uma.urbanpulse.user.User;
import es.uma.urbanpulse.user.UserRepository;

@Service
public class IncidentService {

	private static final Logger log = LoggerFactory.getLogger(IncidentService.class);
	private static final int MAP_RESULT_LIMIT = 500;
	static final int MAX_ASSIGNED_PAGE_SIZE = 50;
	static final int MAX_MINE_PAGE_SIZE = 50;
	private static final int DETAIL_REPORT_PHOTOS = 3;

	/** Around the point of a report: to look for incidents to join, and to accept joining one. */
	public static final int NEARBY_RADIUS_METRES = 200;
	private static final int NEARBY_RESULT_LIMIT = 10;
	/** The shortest degree of latitude, at the equator. */
	private static final double METRES_PER_DEGREE = 110_574;

	private final IncidentRepository incidentRepository;
	private final AttachmentRepository attachmentRepository;
	private final ReportRepository reportRepository;
	private final UserRepository userRepository;
	private final StatusChangeRepository statusChangeRepository;
	private final Outbox outbox;
	private final BusinessMetrics businessMetrics;

	public IncidentService(
			IncidentRepository incidentRepository,
			AttachmentRepository attachmentRepository,
			ReportRepository reportRepository,
			UserRepository userRepository,
			StatusChangeRepository statusChangeRepository,
			Outbox outbox,
			BusinessMetrics businessMetrics) {
		this.incidentRepository = incidentRepository;
		this.attachmentRepository = attachmentRepository;
		this.reportRepository = reportRepository;
		this.userRepository = userRepository;
		this.statusChangeRepository = statusChangeRepository;
		this.outbox = outbox;
		this.businessMetrics = businessMetrics;
	}

	/** Creates the incident of a report taken out of another one. The operator who does it starts its history. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Incident registerSplit(Report report, TokenSubject caller) {
		Incident incident = register(report.getTitle(), report.getDescription(), report.getCategory(),
				report.getLocation(), userRepository.getReferenceById(caller.userId()));
		outbox.recordEvent("IncidentStatusChanged", incident.getId(), caller,
				new IncidentStatusChanged(null, incident.getStatus(), null));
		return incident;
	}

	/** Creates an incident with its first history entry, in the name of whoever registers it. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Incident register(String title, String description, Category category, Point location, User registeredBy) {
		Incident incident = incidentRepository.save(new Incident(title, description, category, location));
		statusChangeRepository.save(new StatusChange(
				incident, null, IncidentStatus.REPORTED, registeredBy, incident.getCreatedAt(), null));
		businessMetrics.incidentCreated(category == null ? "uncategorized" : category.getName());
		return incident;
	}

	/** Closes the source of a merge, whose reports the caller moves to the target in the same transaction. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void closeAsMerged(Incident source, Incident target, TokenSubject caller) {
		IncidentStatus previous = source.getStatus();
		source.mergeInto(target);
		recordChange(source, previous, null, caller);
	}

	/** The open incidents around the point where the citizen places a problem, so that they can join one. */
	@Transactional(readOnly = true)
	public List<NearbyIncidentResponse> findNearby(double latitude, double longitude, TokenSubject caller) {
		// 1 % wider than the radius: the length of a degree changes with the latitude.
		double latitudeDelta = NEARBY_RADIUS_METRES * 1.01 / METRES_PER_DEGREE;
		double longitudeDelta = Math.min(360, latitudeDelta / Math.cos(Math.toRadians(latitude)));
		return incidentRepository.findNearby(longitude, latitude, NEARBY_RADIUS_METRES,
				longitude - longitudeDelta, latitude - latitudeDelta,
				longitude + longitudeDelta, latitude + latitudeDelta,
				caller.userId(), NEARBY_RESULT_LIMIT).stream()
				.map(incident -> new NearbyIncidentResponse(
						incident.getId(),
						incident.getTitle(),
						incident.getCategoryId(),
						incident.getCategoryName(),
						IncidentStatus.fromId(incident.getStatusId()),
						incident.getReportCount(),
						roundCoordinate(incident.getLatitude()),
						roundCoordinate(incident.getLongitude()),
						incident.getReportedByMe()))
				.toList();
	}

	/** To 4 decimals, about 11 m. */
	private static double roundCoordinate(double degrees) {
		return Math.round(degrees * 10_000) / 10_000.0;
	}

	@Transactional(readOnly = true)
	public IncidentMapResponse findWithinBounds(IncidentMapQueryParameters query, TokenSubject caller) {
		IncidentBounds bounds = query.toBounds();
		List<IncidentMapProjection> candidates;
		if (caller.role() == Role.CITIZEN) {
			candidates = incidentRepository.findWithinBoundsForReporter(
						bounds.west(), bounds.south(), bounds.east(), bounds.north(),
						caller.userId(), statusId(query), query.getCategoryId(),
						query.isUncategorized(), priorityName(query), query.getCreatedAfter(), query.getCreatedBefore(),
						MAP_RESULT_LIMIT + 1);
		}
		else if (caller.role() == Role.TECHNICIAN) {
			candidates = incidentRepository.findWithinBoundsForAssignee(
						bounds.west(), bounds.south(), bounds.east(), bounds.north(),
						caller.userId(), statusId(query), query.getCategoryId(),
						query.isUncategorized(), priorityName(query), query.getCreatedAfter(), query.getCreatedBefore(),
						MAP_RESULT_LIMIT + 1);
		}
		else if (caller.role() == Role.OPERATOR) {
			candidates = incidentRepository.findWithinBounds(
						bounds.west(), bounds.south(), bounds.east(), bounds.north(),
						statusId(query), query.getCategoryId(), query.isUncategorized(),
						priorityName(query), query.getCreatedAfter(), query.getCreatedBefore(), MAP_RESULT_LIMIT + 1);
		}
		else {
			throw new IncidentAccessDeniedException();
		}
		boolean truncated = candidates.size() > MAP_RESULT_LIMIT;
		List<IncidentResponse> incidents = candidates.stream()
				.limit(MAP_RESULT_LIMIT)
				.map(IncidentService::toResponse)
				.toList();
		return new IncidentMapResponse(incidents, truncated);
	}

	/** Returns one bounded page, scoped to the caller's role before optional filters are applied. */
	@Transactional(readOnly = true)
	public IncidentPageResponse findPage(IncidentQueryParameters query, TokenSubject caller) {
		requireIncidentReader(caller);
		List<Incident> fetched = incidentRepository.findNextPage(
				query, caller, query.cursorPosition(),
				query.getSortBy(), query.getSortDirection(), query.getSize() + 1);
		boolean hasMore = fetched.size() > query.getSize();
		List<Incident> page = fetched.stream().limit(query.getSize()).toList();
		Map<UUID, String> descriptions = descriptionsFor(page, caller);
		List<IncidentResponse> incidents = page.stream()
				.map(incident -> toResponse(incident, caller, descriptions.get(incident.getId()), List.of()))
				.toList();
		String nextCursor = hasMore
				? cursorFor(page.get(page.size() - 1), query.getSortBy(), query.getSortDirection())
				: null;
		return new IncidentPageResponse(incidents, query.getSize(), hasMore, nextCursor);
	}

	private static String cursorFor(Incident incident, String sortBy, String sortDirection) {
		int priorityRank = sortDirection.equals("asc")
				? incident.getPriorityRank() : incident.getPriorityRankDesc();
		return new IncidentCursor(sortBy, sortDirection, incident.getCreatedAt(), incident.getId(),
				priorityRank).encode();
	}

	private static Integer statusId(IncidentQueryFilters query) {
		return query.getStatus() == null ? null : query.getStatus().getId();
	}

	private static String priorityName(IncidentQueryFilters query) {
		return query.getPriority() == null ? null : query.getPriority().name();
	}

	@Transactional(readOnly = true)
	public IncidentResponse findById(UUID id, TokenSubject caller) {
		requireIncidentReader(caller);
		Incident incident = load(id);
		if (caller.role() == Role.TECHNICIAN) {
			requireAssignee(incident, caller);
		}
		// A citizen reads the incidents they have a report in.
		String description = descriptionsFor(List.of(incident), caller).get(id);
		if (description == null && caller.role() == Role.CITIZEN) {
			throw new IncidentAccessDeniedException();
		}
		List<IncidentPhotoResponse> photos = photosFor(id, caller).stream()
				.map(IncidentPhotoService::toResponse)
				.toList();
		return toResponse(incident, caller, description, photos);
	}

	/**
	 * The description each caller reads, by incident: staff, the one of the incident; a citizen, the one of their
	 * own report, and none for the incidents they have no report in.
	 */
	private Map<UUID, String> descriptionsFor(List<Incident> incidents, TokenSubject caller) {
		Map<UUID, String> descriptions = new HashMap<>();
		if (caller.role() == Role.CITIZEN) {
			reportRepository.findByReporter_IdAndIncident_IdInOrderByCreatedAtAscIdAsc(
					caller.userId(), incidents.stream().map(Incident::getId).toList())
				.forEach(report -> descriptions.putIfAbsent(report.getIncident().getId(), report.getDescription()));
		}
		else {
			incidents.forEach(incident -> descriptions.put(incident.getId(), incident.getDescription()));
		}
		return descriptions;
	}

	/**
	 * The photos of the reports, only their own for a citizen, and then the ones of the technician. Bounded for
	 * everyone: an incident can have any number of reports, and staff read them by pages.
	 */
	private List<Attachment> photosFor(UUID incidentId, TokenSubject caller) {
		List<Attachment> photos = new ArrayList<>(caller.role() == Role.CITIZEN
				? attachmentRepository.findByReporterInIncident(caller.userId(), incidentId)
				: attachmentRepository.findByIncidentIdAndReportIsNotNullOrderByIdAsc(
						incidentId, Limit.of(DETAIL_REPORT_PHOTOS)));
		photos.addAll(attachmentRepository.findByIncidentIdAndReportIsNullOrderByIdAsc(incidentId));
		return photos;
	}

	@Transactional(readOnly = true)
	public AssignedIncidentPageResponse findAssigned(TokenSubject caller, int page, int size) {
		if (caller.role() != Role.TECHNICIAN) {
			throw new IncidentAccessDeniedException();
		}
		int boundedSize = Math.min(size, MAX_ASSIGNED_PAGE_SIZE);
		Slice<Incident> loaded = incidentRepository.findByAssignee_IdAndStatusInOrderByCreatedAtDescIdDesc(
				caller.userId(), IncidentStatus.ACTIVE, PageRequest.of(page, boundedSize));
		List<IncidentResponse> incidents = loaded.map(incident -> toResponse(incident, caller)).getContent();
		return new AssignedIncidentPageResponse(incidents, page, boundedSize, loaded.hasNext());
	}

	/** One bounded page of the incidents of the reports of the citizen, newest first, every status included. */
	@Transactional(readOnly = true)
	public CitizenIncidentPageResponse findMine(TokenSubject caller, int page, int size) {
		if (caller.role() != Role.CITIZEN) {
			throw new IncidentAccessDeniedException();
		}
		int boundedSize = Math.min(size, MAX_MINE_PAGE_SIZE);
		Pageable request = PageRequest.of(page, boundedSize);
		if (request.getOffset() > Integer.MAX_VALUE) {
			throw new InvalidIncidentRequestException("page", "La página solicitada está fuera del intervalo permitido.");
		}
		Slice<Report> loaded = reportRepository.findByReporter_IdOrderByCreatedAtDescIdDesc(caller.userId(), request);
		List<IncidentResponse> incidents = loaded
				.map(report -> toResponse(report.getIncident(), caller, report.getDescription(), List.of()))
				.getContent();
		return new CitizenIncidentPageResponse(incidents, page, boundedSize, loaded.hasNext());
	}

	/** REPORTED to VALIDATED, setting the priority in the same step when given. */
	@Transactional
	public IncidentResponse validate(UUID id, ValidateIncidentRequest request, TokenSubject caller) {
		String justification = blankToNull(request.priorityJustification());
		// A body error, so it comes before the 404.
		if (justification != null && request.priority() == null) {
			throw new InvalidIncidentRequestException("priority", "Indica la prioridad si añades una justificación.");
		}
		Incident incident = load(id);
		IncidentStatus previous = incident.getStatus();
		incident.validate(request.priority(), justification);
		IncidentResponse response = recordChange(incident, previous, null, caller);
		if (request.priority() != null) {
			recordPriorityChange(incident, null, caller);
		}
		return response;
	}

	@Transactional
	public IncidentResponse reject(UUID id, RejectIncidentRequest request, TokenSubject caller) {
		Incident incident = load(id);
		IncidentStatus previous = incident.getStatus();
		incident.reject();
		return recordChange(incident, previous, request.reason().trim(), caller);
	}

	@Transactional
	public IncidentResponse assign(UUID id, AssignIncidentRequest request, TokenSubject caller) {
		Incident incident = load(id);
		incident.requireAssignable();
		User technician = userRepository.findById(request.technicianId())
				.filter(user -> user.getRole() == Role.TECHNICIAN)
				.orElseThrow(() -> new InvalidIncidentRequestException("technicianId", "El técnico elegido no existe."));
		IncidentStatus previous = incident.getStatus();
		incident.assign(technician);
		IncidentResponse response = recordChange(incident, previous, null, caller);
		outbox.recordEvent("IncidentAssigned", id, caller, new IncidentAssigned(technician.getId()));
		return response;
	}

	@Transactional
	public IncidentResponse start(UUID id, TokenSubject caller) {
		Incident incident = load(id);
		requireAssignee(incident, caller);
		IncidentStatus previous = incident.getStatus();
		incident.start();
		return recordChange(incident, previous, null, caller);
	}

	@Transactional
	public IncidentResponse resolve(UUID id, ResolveIncidentRequest request, TokenSubject caller) {
		Incident incident = load(id);
		requireAssignee(incident, caller);
		IncidentStatus previous = incident.getStatus();
		incident.resolve();
		return recordChange(incident, previous, request.note().trim(), caller);
	}

	/** Changes the priority of accepted, open work. The history has only status changes, so it gets no entry. */
	@Transactional
	public IncidentResponse changePriority(UUID id, ChangePriorityRequest request, TokenSubject caller) {
		Incident incident = load(id);
		IncidentPriority previous = incident.getPriority();
		String previousJustification = incident.getPriorityJustification();
		incident.changePriority(request.priority(), blankToNull(request.justification()));
		if (previous != incident.getPriority()
				|| !Objects.equals(previousJustification, incident.getPriorityJustification())) {
			recordPriorityChange(incident, previous, caller);
			log.atInfo().setMessage("Incident priority changed")
					.addKeyValue("incidentId", incident.getId())
					.addKeyValue("from", previous)
					.addKeyValue("to", incident.getPriority())
					.addKeyValue("role", caller.role())
					.addKeyValue("userId", caller.userId())
					.log();
		}
		return toResponse(incident, caller);
	}

	/** The complete history of an incident, oldest first. Never exposes who made a change, only their role. */
	@Transactional(readOnly = true)
	public List<StatusChangeResponse> findHistory(UUID id, TokenSubject caller) {
		Incident incident = incidentRepository.findById(id)
				.orElseThrow(() -> new IncidentNotFoundException(id));
		boolean allowed = switch (caller.role()) {
			case OPERATOR -> true;
			case TECHNICIAN -> isUser(incident.getAssignee(), caller);
			case CITIZEN -> reportRepository.existsByReporter_IdAndIncident_Id(caller.userId(), id);
			case ADMINISTRATOR, AUDITOR -> false;
		};
		if (!allowed) {
			throw new IncidentAccessDeniedException();
		}
		return statusChangeRepository.findByIncidentIdOrderByChangedAtAscIdAsc(id).stream()
				.map(change -> new StatusChangeResponse(
						change.getPreviousStatus(),
						change.getNewStatus(),
						change.getChangedAt(),
						change.getChangedBy() == null ? null : change.getChangedBy().getRole(),
						change.getNote()))
				.toList();
	}

	private Incident load(UUID id) {
		return incidentRepository.findById(id).orElseThrow(() -> new IncidentNotFoundException(id));
	}

	/** The roles that read incidents; which ones each of them reads is decided by the query or the caller. */
	static void requireIncidentReader(TokenSubject caller) {
		boolean allowed = switch (caller.role()) {
			case CITIZEN, OPERATOR, TECHNICIAN -> true;
			case ADMINISTRATOR, AUDITOR -> false;
		};
		if (!allowed) {
			throw new IncidentAccessDeniedException();
		}
	}

	static void requireAssignee(Incident incident, TokenSubject caller) {
		if (!isUser(incident.getAssignee(), caller)) {
			throw new IncidentAccessDeniedException();
		}
	}

	public static boolean isUser(User user, TokenSubject caller) {
		return user != null && user.getId().equals(caller.userId());
	}

	private static String blankToNull(String text) {
		if (text == null || text.isBlank()) {
			return null;
		}
		return text.trim();
	}

	private IncidentResponse recordChange(Incident incident, IncidentStatus previous, String note,
			TokenSubject caller) {
		// Flushed here, so that a rejected write is never counted or logged as a change.
		statusChangeRepository.saveAndFlush(new StatusChange(incident, previous, incident.getStatus(),
				userRepository.getReferenceById(caller.userId()), Instant.now().truncatedTo(ChronoUnit.MILLIS), note));
		outbox.recordEvent("IncidentStatusChanged", incident.getId(), caller,
				new IncidentStatusChanged(previous, incident.getStatus(), note));
		businessMetrics.incidentStatusChanged(previous.name(), incident.getStatus().name());
		log.atInfo().setMessage("Incident status changed")
				.addKeyValue("incidentId", incident.getId())
				.addKeyValue("from", previous)
				.addKeyValue("to", incident.getStatus())
				.addKeyValue("role", caller.role())
				.addKeyValue("userId", caller.userId())
				.log();
		return toResponse(incident, caller);
	}

	private void recordPriorityChange(Incident incident, IncidentPriority previous, TokenSubject caller) {
		outbox.recordEvent("IncidentPriorityChanged", incident.getId(), caller, new IncidentPriorityChanged(
				previous, incident.getPriority(), incident.getPriorityJustification()));
	}

	/** For staff, the only ones who act on an incident. */
	private static IncidentResponse toResponse(Incident incident, TokenSubject caller) {
		return toResponse(incident, caller, incident.getDescription(), List.of());
	}

	/** The assignee is staff-only, and who sent each report is never exposed. */
	private static IncidentResponse toResponse(
			Incident incident, TokenSubject caller, String description, List<IncidentPhotoResponse> photos) {
		Point location = incident.getLocation();
		Category category = incident.getCategory();
		User assignee = caller.role() == Role.CITIZEN ? null : incident.getAssignee();
		return new IncidentResponse(
				incident.getId(),
				incident.getTitle(),
				description,
				location.getY(),
				location.getX(),
				category == null ? null : category.getId(),
				category == null ? null : category.getName(),
				incident.getStatus(),
				incident.getCreatedAt(),
				incident.getPriority(),
				incident.getPriorityJustification(),
				assignee == null ? null : TechnicianResponse.from(assignee),
				incident.getReportCount(),
				incident.getMergedIntoId(),
				photos);
	}

	private static IncidentResponse toResponse(IncidentMapProjection incident) {
		return new IncidentResponse(
				incident.getId(),
				incident.getTitle(),
				incident.getDescription(),
				incident.getLatitude(),
				incident.getLongitude(),
				incident.getCategoryId(),
				incident.getCategoryName(),
				IncidentStatus.fromId(incident.getStatusId()),
				incident.getCreatedAt(),
				incident.getPriority() == null ? null : IncidentPriority.valueOf(incident.getPriority()),
				null,
				null,
				incident.getReportCount(),
				null,
				List.of());
	}

}
