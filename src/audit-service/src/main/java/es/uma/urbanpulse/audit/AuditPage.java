package es.uma.urbanpulse.audit;

import java.util.List;

public record AuditPage(List<AuditEntry> items, String nextCursor) {
}
