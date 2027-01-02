package es.uma.urbanpulse.incident;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import es.uma.urbanpulse.auth.TokenSubject;
import es.uma.urbanpulse.incident.api.IncidentAccessDeniedException;
import es.uma.urbanpulse.incident.api.IncidentNotFoundException;
import es.uma.urbanpulse.incident.api.IncidentPhotoNotFoundException;
import es.uma.urbanpulse.incident.api.IncidentPhotoResponse;
import es.uma.urbanpulse.incident.api.InvalidIncidentPhotoException;
import es.uma.urbanpulse.observability.BusinessMetrics;
import es.uma.urbanpulse.outbox.Outbox;
import es.uma.urbanpulse.report.Report;
import es.uma.urbanpulse.report.ReportRepository;
import es.uma.urbanpulse.report.api.ReportNotFoundException;
import es.uma.urbanpulse.user.Role;

/** Attaches the photos of citizens to their reports and the ones of technicians to incidents, and gives access to them. */
@Service
public class IncidentPhotoService {

	private static final int MAX_PHOTOS = 3;

	private static final Logger log = LoggerFactory.getLogger(IncidentPhotoService.class);

	private final IncidentRepository incidentRepository;
	private final AttachmentRepository attachmentRepository;
	private final ReportRepository reportRepository;
	private final PhotoStorage photoStorage;
	private final UnconfirmedPhotoRepository unconfirmedPhotos;
	private final Outbox outbox;
	private final BusinessMetrics businessMetrics;
	private final Duration uploadTimeLimit;
	private final Duration cleanupGracePeriod;
	private final TransactionTemplate readTransaction;
	private final TransactionTemplate writeTransaction;

	public IncidentPhotoService(
			IncidentRepository incidentRepository,
			AttachmentRepository attachmentRepository,
			ReportRepository reportRepository,
			PhotoStorage photoStorage,
			UnconfirmedPhotoRepository unconfirmedPhotos,
			Outbox outbox,
			BusinessMetrics businessMetrics,
			PlatformTransactionManager transactionManager,
			@Value("${urbanpulse.storage.upload-time-limit}") Duration uploadTimeLimit,
			@Value("${urbanpulse.storage.cleanup-grace-period}") Duration cleanupGracePeriod) {
		this.incidentRepository = incidentRepository;
		this.attachmentRepository = attachmentRepository;
		this.reportRepository = reportRepository;
		this.photoStorage = photoStorage;
		this.unconfirmedPhotos = unconfirmedPhotos;
		this.outbox = outbox;
		this.businessMetrics = businessMetrics;
		this.uploadTimeLimit = uploadTimeLimit;
		this.cleanupGracePeriod = cleanupGracePeriod;
		this.readTransaction = new TransactionTemplate(transactionManager);
		this.readTransaction.setReadOnly(true);
		this.writeTransaction = new TransactionTemplate(transactionManager);
	}

	/**
	 * Attaches photos of the assigned technician to an incident. It also accepts the ones of a citizen with a report
	 * in it and attaches them to that report, until the mobile app sends them to {@link #uploadToReport} (#209).
	 */
	public List<IncidentPhotoResponse> upload(UUID incidentId, List<MultipartFile> files, TokenSubject caller) {
		if (caller.role() == Role.CITIZEN) {
			return uploadToReport(ownReportIn(incidentId, caller), files, caller);
		}
		return upload(files, caller,
				() -> new Target(this.incidentRepository.findById(incidentId)
						.orElseThrow(() -> new IncidentNotFoundException(incidentId)), null),
				() -> new Target(this.incidentRepository.findByIdForUpdate(incidentId)
						.orElseThrow(() -> new IncidentNotFoundException(incidentId)), null));
	}

	/** Attaches photos of a citizen to their own report. */
	public List<IncidentPhotoResponse> uploadToReport(UUID reportId, List<MultipartFile> files, TokenSubject caller) {
		return upload(files, caller,
				() -> Target.of(this.reportRepository.findById(reportId)
						.orElseThrow(() -> new ReportNotFoundException(reportId))),
				() -> Target.of(this.reportRepository.findByIdForUpdate(reportId)
						.orElseThrow(() -> new ReportNotFoundException(reportId))));
	}

	private UUID ownReportIn(UUID incidentId, TokenSubject caller) {
		if (!this.incidentRepository.existsById(incidentId)) {
			throw new IncidentNotFoundException(incidentId);
		}
		return this.reportRepository
				.findByReporter_IdAndIncident_IdInOrderByCreatedAtAscIdAsc(caller.userId(), List.of(incidentId))
				.stream()
				.findFirst()
				.map(Report::getId)
				.orElseThrow(IncidentAccessDeniedException::new);
	}

	/**
	 * Attaches all the photos or none. The upload to the storage runs between two short transactions, so that a slow
	 * storage never holds a database connection or a lock. The photos are noted down before sending them:
	 * whatever happens next, {@link UnconfirmedPhotoCleaner} deletes the ones without a saved attachment.
	 */
	private List<IncidentPhotoResponse> upload(List<MultipartFile> files, TokenSubject caller,
			Supplier<Target> find, Supplier<Target> findAndLock) {
		int photoCount = files == null ? 0 : files.size();
		UUID incidentId = this.readTransaction.execute(status -> {
			Target target = find.get();
			verifyCanAttach(target, photoCount, caller);
			return target.incident().getId();
		});
		List<NewPhoto> photos = validate(incidentId, files);

		List<String> storageKeys = photos.stream().map(NewPhoto::storageKey).toList();
		this.unconfirmedPhotos.add(storageKeys, this.cleanupGracePeriod);
		List<String> storedKeys = new ArrayList<>(photos.size());
		SavedPhotos saved;
		try {
			storeAll(photos, storedKeys);
			saved = this.writeTransaction.execute(status -> saveAll(findAndLock.get(), photos, caller));
		}
		catch (RuntimeException exception) {
			forgetNeverStored(storageKeys, storedKeys);
			throw exception;
		}

		for (IncidentPhotoResponse photo : saved.photos()) {
			log.atInfo().setMessage("Incident photo stored")
					.addKeyValue("incidentId", saved.incidentId())
					.addKeyValue("photoId", photo.id())
					.addKeyValue("contentType", photo.contentType())
					.addKeyValue("sizeBytes", photo.sizeBytes())
					.log();
		}
		this.businessMetrics.incidentPhotosUploaded(saved.photos().size());
		return saved.photos();
	}

	/** Returns a URL that shows the photo and expires in a few minutes. */
	@Transactional(readOnly = true)
	public URI temporaryUrl(UUID incidentId, UUID photoId, TokenSubject caller) {
		IncidentService.requireIncidentReader(caller);
		Incident incident = this.incidentRepository.findById(incidentId)
				.orElseThrow(() -> new IncidentNotFoundException(incidentId));
		if (caller.role() == Role.TECHNICIAN) {
			IncidentService.requireAssignee(incident, caller);
		}
		boolean citizen = caller.role() == Role.CITIZEN;
		if (citizen && !this.reportRepository.existsByReporter_IdAndIncident_Id(caller.userId(), incidentId)) {
			throw new IncidentAccessDeniedException();
		}
		Attachment attachment = this.attachmentRepository.findByIdAndIncidentId(photoId, incidentId)
				.orElseThrow(() -> new IncidentPhotoNotFoundException(incidentId, photoId));
		// A citizen sees the photos of their reports and the ones of the technician, which have no report.
		if (citizen && attachment.getReport() != null
				&& !IncidentService.isUser(attachment.getReport().getReporter(), caller)) {
			throw new IncidentAccessDeniedException();
		}
		return this.photoStorage.temporaryUrl(attachment.getStorageKey(), attachment.getFileType());
	}

	public static IncidentPhotoResponse toResponse(Attachment attachment) {
		return new IncidentPhotoResponse(
				attachment.getId(),
				"/api/incidents/" + attachment.getIncident().getId() + "/photos/" + attachment.getId(),
				attachment.getFileType(),
				attachment.getFileSize(),
				attachment.getReport() == null,
				attachment.getCreatedAt());
	}

	private void verifyCanAttach(Target target, int photoCount, TokenSubject caller) {
		Report report = target.report();
		boolean allowed = report == null
				? caller.role() == Role.TECHNICIAN && IncidentService.isUser(target.incident().getAssignee(), caller)
				: IncidentService.isUser(report.getReporter(), caller);
		if (!allowed) {
			throw new IncidentAccessDeniedException();
		}
		if (photoCount == 0) {
			throw new InvalidIncidentPhotoException("Debes adjuntar al menos una fotografía.");
		}
		long stored = report == null
				? this.attachmentRepository.countByIncidentIdAndReportIsNull(target.incident().getId())
				: this.attachmentRepository.countByReportId(report.getId());
		if (stored + photoCount > MAX_PHOTOS) {
			throw new InvalidIncidentPhotoException("No se pueden adjuntar más de " + MAX_PHOTOS + " fotografías a "
					+ (report == null ? "una incidencia." : "un reporte."));
		}
	}

	private static List<NewPhoto> validate(UUID incidentId, List<MultipartFile> files) {
		List<NewPhoto> photos = new ArrayList<>(files.size());
		for (MultipartFile file : files) {
			if (file == null) {
				throw new InvalidIncidentPhotoException("Debes adjuntar al menos una fotografía.");
			}
			byte[] content = readBytes(file);
			PhotoFormat format = PhotoFormat.validate(file.getContentType(), content);
			photos.add(new NewPhoto("incidents/" + incidentId + "/" + UUID.randomUUID(), content, format.mediaType()));
		}
		return photos;
	}

	/** Adds to {@code storedKeys} every photo that is, or may be, in the storage, also when it fails. */
	private void storeAll(List<NewPhoto> photos, List<String> storedKeys) {
		long deadline = System.nanoTime() + this.uploadTimeLimit.toNanos();
		for (NewPhoto photo : photos) {
			long startedAt = System.nanoTime();
			String result = "error";
			try {
				this.photoStorage.store(photo.storageKey(), photo.content(), photo.contentType(),
						Duration.ofNanos(deadline - startedAt));
				storedKeys.add(photo.storageKey());
				result = "stored";
			}
			catch (PhotoStorageUnavailableException exception) {
				if (exception.isPhotoMayBeStored()) {
					storedKeys.add(photo.storageKey());
				}
				result = exception.getReason();
				throw exception;
			}
			finally {
				this.businessMetrics.photoUpload(result, Duration.ofNanos(System.nanoTime() - startedAt));
			}
		}
	}

	private SavedPhotos saveAll(Target target, List<NewPhoto> photos, TokenSubject caller) {
		// Locked and verified again: the assignee, the number of photos or the incident of the report may have changed
		// during the upload.
		verifyCanAttach(target, photos.size(), caller);
		if (!this.unconfirmedPhotos.confirm(photos.stream().map(NewPhoto::storageKey).toList())) {
			// The request took longer than the grace period and the photos are being deleted.
			throw new PhotoStorageUnavailableException(PhotoStorageUnavailableException.TIME_LIMIT, true);
		}
		UUID reportId = target.report() == null ? null : target.report().getId();
		List<IncidentPhotoResponse> saved = new ArrayList<>(photos.size());
		for (NewPhoto photo : photos) {
			Attachment attachment = this.attachmentRepository.saveAndFlush(new Attachment(
					target.incident(), target.report(), photo.storageKey(), photo.contentType(), photo.content().length));
			this.outbox.recordEvent("PhotoAttached", target.incident().getId(), caller,
					new PhotoAttached(attachment.getId(), reportId));
			saved.add(toResponse(attachment));
		}
		return new SavedPhotos(target.incident().getId(), saved);
	}

	/** The photos that never reached the storage need no clean-up. If this fails, the clean-up just finds nothing. */
	private void forgetNeverStored(List<String> storageKeys, List<String> storedKeys) {
		List<String> neverStored = storageKeys.stream().filter(key -> !storedKeys.contains(key)).toList();
		if (neverStored.isEmpty()) {
			return;
		}
		try {
			this.unconfirmedPhotos.remove(neverStored);
		}
		catch (RuntimeException exception) {
			log.atWarn().setMessage("Unconfirmed photos not forgotten")
					.addKeyValue("errorType", exception.getClass().getSimpleName())
					.log();
		}
	}

	private static byte[] readBytes(MultipartFile file) {
		try {
			return file.getBytes();
		}
		catch (IOException exception) {
			throw new UncheckedIOException("Could not read uploaded photo bytes", exception);
		}
	}

	/** Where the photos go: a report of a citizen, or the incident itself, without a report, for the technician. */
	private record Target(Incident incident, Report report) {

		static Target of(Report report) {
			return new Target(report.getIncident(), report);
		}

	}

	/** The incident is the one that the report is in when its photos are saved. */
	private record SavedPhotos(UUID incidentId, List<IncidentPhotoResponse> photos) {
	}

	private record NewPhoto(String storageKey, byte[] content, String contentType) {
	}

}
