package es.uma.urbanpulse.audit.entry;

import java.util.List;

public record AuditPage(List<AuditEntry> items, String nextCursor) {
}
