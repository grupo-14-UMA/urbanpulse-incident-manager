package es.uma.urbanpulse.audit;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

@Service
class AuditQueryService {

	private static final int MAX_SIZE = 100;
	private final AuditEventRepository repository;

	AuditQueryService(AuditEventRepository repository) {
		this.repository = repository;
	}

	AuditPage page(UUID incidentId, UUID actorId, String role, String type, Instant from, Instant to, String cursor,
			int requestedSize, boolean ascending) {
		if (requestedSize < 1 || requestedSize > MAX_SIZE) {
			throw new IllegalArgumentException("El tamaño de página debe estar entre 1 y 100.");
		}
		if (from != null && to != null && !from.isBefore(to)) {
			throw new IllegalArgumentException("El inicio del intervalo debe ser anterior al final.");
		}
		AuditCursor decoded = AuditCursor.decode(cursor);
		List<AuditEntry> entries = repository.list(incidentId, actorId, role, type, from, to,
				decoded == null ? null : decoded.occurredAt(), decoded == null ? null : decoded.id(), ascending,
				requestedSize + 1);
		boolean hasMore = entries.size() > requestedSize;
		List<AuditEntry> items = hasMore ? entries.subList(0, requestedSize) : entries;
		String next = hasMore ? new AuditCursor(items.getLast().occurredAt(), items.getLast().id()).encode() : null;
		return new AuditPage(items, next);
	}

}
