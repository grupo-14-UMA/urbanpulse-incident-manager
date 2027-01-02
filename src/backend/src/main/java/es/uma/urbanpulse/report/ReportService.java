package es.uma.urbanpulse.report;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.locationtech.jts.geom.Point;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.category.Category;
import es.uma.urbanpulse.category.CategoryRepository;
import es.uma.urbanpulse.incident.AttachmentRepository;
import es.uma.urbanpulse.incident.Incident;
import es.uma.urbanpulse.incident.IncidentPhotoService;
import es.uma.urbanpulse.incident.IncidentRepository;
import es.uma.urbanpulse.incident.IncidentService;
import es.uma.urbanpulse.incident.api.IncidentAccessDeniedException;
import es.uma.urbanpulse.incident.api.IncidentNotFoundException;
import es.uma.urbanpulse.incident.api.IncidentPhotoResponse;
import es.uma.urbanpulse.incident.api.InvalidCategoryException;
import es.uma.urbanpulse.incident.api.InvalidIncidentRequestException;
import es.uma.urbanpulse.observability.BusinessMetrics;
import es.uma.urbanpulse.outbox.Outbox;
import es.uma.urbanpulse.report.api.CitizenReportPageResponse;
import es.uma.urbanpulse.report.api.IncidentReportPageResponse;
import es.uma.urbanpulse.report.api.ReportCursor;
import es.uma.urbanpulse.report.api.ReportNotFoundException;
import es.uma.urbanpulse.report.api.ReportResponse;
import es.uma.urbanpulse.report.api.SubmitReportRequest;
import es.uma.urbanpulse.user.User;
import es.uma.urbanpulse.user.UserRepository;

/** Registers the reports of the citizens, each one in a new incident or in an open one nearby, and reads them. */
@Service
public class ReportService {

	private static final Logger log = LoggerFactory.getLogger(ReportService.class);

	private final ReportRepository reportRepository;
	private final IncidentService incidentService;
	private final IncidentRepository incidentRepository;
	private final AttachmentRepository attachmentRepository;
	private final CategoryRepository categoryRepository;
	private final UserRepository userRepository;
	private final Outbox outbox;
	private final BusinessMetrics businessMetrics;
	private final TransactionTemplate transaction;

	public ReportService(
			ReportRepository reportRepository,
			IncidentService incidentService,
			IncidentRepository incidentRepository,
			AttachmentRepository attachmentRepository,
			CategoryRepository categoryRepository,
			UserRepository userRepository,
			Outbox outbox,
			BusinessMetrics businessMetrics,
			PlatformTransactionManager transactionManager) {
		this.reportRepository = reportRepository;
		this.incidentService = incidentService;
		this.incidentRepository = incidentRepository;
		this.attachmentRepository = attachmentRepository;
		this.categoryRepository = categoryRepository;
		this.userRepository = userRepository;
		this.outbox = outbox;
		this.businessMetrics = businessMetrics;
		this.transaction = new TransactionTemplate(transactionManager);
	}

	/** The report, and whether this request created it or it was already stored by a previous attempt. */
	public record Submission(ReportResponse report, boolean created) {
	}

	/** Registers a report of the given citizen, taken from the token. Repeating it with the same id is harmless. */
	public Submission submit(SubmitReportRequest request, TokenSubject caller) {
		try {
			return this.transaction.execute(status -> findStored(request.id(), caller)
				.orElseGet(() -> create(request, caller)));
		}
		catch (DataIntegrityViolationException exception) {
			// A simultaneous attempt with the same id was stored first, and this one was rolled back.
			return this.transaction.execute(status -> findStored(request.id(), caller))
				.orElseThrow(() -> exception);
		}
	}

	private Optional<Submission> findStored(UUID id, TokenSubject caller) {
		if (id == null) {
			return Optional.empty();
		}
		return this.reportRepository.findById(id).map(report -> {
			if (!IncidentService.isUser(report.getReporter(), caller)) {
				throw ReportConflictException.idTaken();
			}
			return new Submission(toResponse(report, photosOf(List.of(report))), false);
		});
	}

	private Submission create(SubmitReportRequest request, TokenSubject caller) {
		Category category = request.categoryId() == null
				? null
				: this.categoryRepository.findById(request.categoryId())
						.orElseThrow(() -> new InvalidCategoryException(request.categoryId()));
		User reporter = this.userRepository.getReferenceById(caller.userId());
		String title = request.title().trim();
		String description = request.description().trim();
		Point location = Wgs84.point(request.longitude(), request.latitude());

		boolean newIncident = request.incidentId() == null;
		Incident incident;
		if (newIncident) {
			incident = this.incidentService.register(title, description, category, location, reporter);
		}
		else {
			incident = this.incidentRepository.findByIdForUpdate(request.incidentId())
				.orElseThrow(() -> new IncidentNotFoundException(request.incidentId()));
			// Another attempt may have stored the report while this one waited for the lock.
			Optional<Submission> stored = findStored(request.id(), caller);
			if (stored.isPresent()) {
				return stored.get();
			}
			verifyCanJoin(incident, request, caller);
			this.incidentRepository.addToReportCount(incident.getId(), 1);
		}
		Report report = this.reportRepository.saveAndFlush(
				new Report(request.id(), incident, reporter, title, description, location, category));
		this.outbox.recordEvent("ReportSubmitted", incident.getId(), caller, new ReportSubmitted(
				report.getId(), newIncident, request.latitude(), request.longitude(),
				category == null ? null : category.getId()));

		this.businessMetrics.reportSubmitted(newIncident);
		log.atInfo().setMessage("Report submitted")
				.addKeyValue("reportId", report.getId())
				.addKeyValue("incidentId", incident.getId())
				.addKeyValue("newIncident", newIncident)
				.addKeyValue("categoryId", category == null ? null : category.getId())
				.addKeyValue("userId", caller.userId())
				.log();
		return new Submission(toResponse(report, Map.of()), true);
	}

	/** The incident row is locked, so its status and its reports cannot change until the report is stored. */
	private void verifyCanJoin(Incident incident, SubmitReportRequest request, TokenSubject caller) {
		incident.requireOpen();
		if (this.reportRepository.existsByReporter_IdAndIncident_Id(caller.userId(), incident.getId())) {
			throw ReportConflictException.alreadyReported(incident.getId());
		}
		if (!this.incidentRepository.isWithin(incident.getId(), request.longitude(), request.latitude(),
				IncidentService.NEARBY_RADIUS_METRES)) {
			throw new InvalidIncidentRequestException("incidentId", "La incidencia está a más de "
					+ IncidentService.NEARBY_RADIUS_METRES + " m de la localización del reporte.");
		}
	}

	/** One bounded page of the reports of the citizen, newest first, whatever the status of their incidents. */
	@Transactional(readOnly = true)
	public CitizenReportPageResponse findMine(TokenSubject caller, int page, int size) {
		Pageable request = PageRequest.of(page, size);
		if (request.getOffset() > Integer.MAX_VALUE) {
			throw new InvalidIncidentRequestException("page",
					"La página solicitada está fuera del intervalo permitido.");
		}
		Slice<Report> loaded = this.reportRepository.findByReporter_IdOrderByCreatedAtDescIdDesc(
				caller.userId(), request);
		List<ReportResponse> reports = loaded.map(report -> toResponse(report, Map.of())).getContent();
		return new CitizenReportPageResponse(reports, page, size, loaded.hasNext());
	}

	/** Read by its author, the operators and the technician assigned to its incident. */
	@Transactional(readOnly = true)
	public ReportResponse findById(UUID id, TokenSubject caller) {
		Report report = this.reportRepository.findById(id).orElseThrow(() -> new ReportNotFoundException(id));
		boolean allowed = switch (caller.role()) {
			case CITIZEN -> IncidentService.isUser(report.getReporter(), caller);
			case OPERATOR -> true;
			case TECHNICIAN -> IncidentService.isUser(report.getIncident().getAssignee(), caller);
			case ADMINISTRATOR, AUDITOR -> false;
		};
		if (!allowed) {
			throw new IncidentAccessDeniedException();
		}
		return toResponse(report, photosOf(List.of(report)));
	}

	/** One bounded page of the reports of an incident, oldest first, for the operators and its technician. */
	@Transactional(readOnly = true)
	public IncidentReportPageResponse findByIncident(UUID incidentId, String cursor, int size, TokenSubject caller) {
		ReportCursor position = cursor == null ? null : ReportCursor.decode(cursor);
		Incident incident = this.incidentRepository.findById(incidentId)
			.orElseThrow(() -> new IncidentNotFoundException(incidentId));
		boolean allowed = switch (caller.role()) {
			case CITIZEN -> false;
			case OPERATOR -> true;
			case TECHNICIAN -> IncidentService.isUser(incident.getAssignee(), caller);
			case ADMINISTRATOR, AUDITOR -> false;
		};
		if (!allowed) {
			throw new IncidentAccessDeniedException();
		}
		Limit limit = Limit.of(size + 1);
		List<Report> fetched = position == null
				? this.reportRepository.findByIncident_IdOrderByCreatedAtAscIdAsc(incidentId, limit)
				: this.reportRepository.findNextPage(incidentId, position.createdAt(), position.id(), limit);
		boolean hasMore = fetched.size() > size;
		List<Report> page = fetched.stream().limit(size).toList();
		Map<UUID, List<IncidentPhotoResponse>> photos = photosOf(page);
		String nextCursor = hasMore
				? new ReportCursor(page.getLast().getCreatedAt(), page.getLast().getId()).encode() : null;
		return new IncidentReportPageResponse(
				page.stream().map(report -> toResponse(report, photos)).toList(), size, hasMore, nextCursor);
	}

	/** The photos of these reports, at most 3 each, in a single query. */
	private Map<UUID, List<IncidentPhotoResponse>> photosOf(List<Report> reports) {
		if (reports.isEmpty()) {
			return Map.of();
		}
		return this.attachmentRepository.findByReportIdInOrderByIdAsc(reports.stream().map(Report::getId).toList())
			.stream()
			.collect(Collectors.groupingBy(attachment -> attachment.getReport().getId(),
					Collectors.mapping(IncidentPhotoService::toResponse, Collectors.toList())));
	}

	private static ReportResponse toResponse(Report report, Map<UUID, List<IncidentPhotoResponse>> photos) {
		Category category = report.getCategory();
		return new ReportResponse(
				report.getId(),
				report.getIncident().getId(),
				report.getIncident().getStatus(),
				report.getTitle(),
				report.getDescription(),
				report.getLocation().getY(),
				report.getLocation().getX(),
				category == null ? null : category.getId(),
				category == null ? null : category.getName(),
				report.getCreatedAt(),
				report.getMergedFromIncidentId(),
				photos.getOrDefault(report.getId(), List.of()));
	}

}
