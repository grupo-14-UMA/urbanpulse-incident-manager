package es.uma.urbanpulse.dashboard;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import es.uma.urbanpulse.dashboard.DashboardIndicators.CategoryCount;
import es.uma.urbanpulse.dashboard.DashboardIndicators.StatusCount;
import es.uma.urbanpulse.incident.IncidentStatus;

/** Computes the figures with two aggregations. Their columns are in the indexes of V16, to avoid reading the table. */
@Repository
class DashboardRepository {

	private final JdbcClient jdbc;

	DashboardRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** A null assignee means every incident, and a null limit of the resolution period leaves it open. */
	DashboardIndicators compute(DashboardQueryParameters filters, UUID assigneeId, Instant today,
			Instant resolvedAfter, Instant resolvedBefore, Instant now) {
		List<Group> groups = countByStatusAndCategory(filters, assigneeId, today);
		Resolution resolution = summarizeResolved(filters, assigneeId, resolvedAfter, resolvedBefore);
		return new DashboardIndicators(
				sum(groups, group -> IncidentStatus.ACTIVE.contains(group.status())),
				groups.stream().filter(group -> group.status() != IncidentStatus.REJECTED)
						.mapToLong(Group::today).sum(),
				resolution.count(),
				resolution.avgHours(),
				Stream.of(IncidentStatus.values())
						.filter(status -> status != IncidentStatus.MERGED)
						.map(status -> new StatusCount(status, sum(groups, group -> group.status() == status)))
						.toList(),
				byCategory(groups),
				now);
	}

	private List<Group> countByStatusAndCategory(DashboardQueryParameters filters, UUID assigneeId, Instant today) {
		Conditions conditions = new Conditions(filters, assigneeId);
		conditions.sql.append(" AND \"status_id\" <> ").append(IncidentStatus.MERGED.getId());
		conditions.between("created_at", filters.getCreatedAfter(), filters.getCreatedBefore());
		conditions.parameters.put("today", today.atOffset(ZoneOffset.UTC));
		return jdbc.sql("""
				SELECT counted.*, category."name"
				FROM (
				    SELECT "status_id", "category_id", count(*) AS total,
				        count(*) FILTER (WHERE "created_at" >= :today) AS today
				    FROM "Incident"
				    WHERE %s
				    GROUP BY "status_id", "category_id"
				) counted
				LEFT JOIN "Category" category ON category."id" = counted."category_id"
				""".formatted(conditions.sql))
				.params(conditions.parameters)
				.query((row, number) -> new Group(IncidentStatus.fromId(row.getInt("status_id")),
						row.getObject("category_id", Integer.class), row.getString("name"),
						row.getLong("total"), row.getLong("today")))
				.list();
	}

	private Resolution summarizeResolved(DashboardQueryParameters filters, UUID assigneeId, Instant after,
			Instant before) {
		Conditions conditions = new Conditions(filters, assigneeId);
		// Written even without limits: it is the predicate of the partial indexes.
		conditions.sql.append(" AND \"resolved_at\" IS NOT NULL");
		conditions.between("resolved_at", after, before);
		return jdbc.sql("""
				SELECT count(*) AS total,
				    round(extract(epoch FROM avg("resolved_at" - "created_at")) / 3600, 2)::float8 AS hours
				FROM "Incident"
				WHERE %s
				""".formatted(conditions.sql))
				.params(conditions.parameters)
				.query((row, number) -> new Resolution(row.getLong("total"), row.getObject("hours", Double.class)))
				.single();
	}

	private static List<CategoryCount> byCategory(List<Group> groups) {
		Map<Integer, CategoryCount> counts = new HashMap<>();
		groups.forEach(group -> counts.merge(group.categoryId(),
				new CategoryCount(group.categoryId(), group.categoryName(), group.total()),
				(left, right) -> new CategoryCount(left.categoryId(), left.categoryName(),
						left.count() + right.count())));
		return counts.values().stream()
				.sorted(Comparator.comparingLong(CategoryCount::count).reversed()
						.thenComparing(CategoryCount::categoryId, Comparator.nullsLast(Comparator.naturalOrder())))
				.toList();
	}

	private static long sum(List<Group> groups, Predicate<Group> condition) {
		return groups.stream().filter(condition).mapToLong(Group::total).sum();
	}

	private record Group(IncidentStatus status, Integer categoryId, String categoryName, long total, long today) {
	}

	private record Resolution(long count, Double avgHours) {
	}

	/** Only the filters present, so that PostgreSQL can choose the index of each combination. */
	private static final class Conditions {

		private final StringBuilder sql = new StringBuilder("TRUE");
		private final Map<String, Object> parameters = new HashMap<>();

		Conditions(DashboardQueryParameters filters, UUID assigneeId) {
			add("assignee_id", "=", "assigneeId", assigneeId);
			add("category_id", "=", "categoryId", filters.getCategoryId());
			add("priority", "=", "priority", filters.getPriority() == null ? null : filters.getPriority().name());
		}

		/** Includes the start and not the end, as the incident list does. */
		void between(String column, Instant after, Instant before) {
			add(column, ">=", "after", after == null ? null : after.atOffset(ZoneOffset.UTC));
			add(column, "<", "before", before == null ? null : before.atOffset(ZoneOffset.UTC));
		}

		private void add(String column, String operator, String parameter, Object value) {
			if (value != null) {
				sql.append(" AND \"").append(column).append("\" ").append(operator).append(" :").append(parameter);
				parameters.put(parameter, value);
			}
		}

	}

}
