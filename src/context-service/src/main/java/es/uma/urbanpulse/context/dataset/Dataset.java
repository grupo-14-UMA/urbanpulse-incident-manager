package es.uma.urbanpulse.context.dataset;

import java.time.Instant;

/** What a reload needs to know about a configured dataset. */
record Dataset(int id, String name, String url, Instant refreshedAt, int featureCount) {
}
