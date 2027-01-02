package es.uma.urbanpulse.incident;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;
import org.locationtech.jts.geom.Point;

import es.uma.urbanpulse.category.Category;
import es.uma.urbanpulse.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "\"Incident\"")
public class Incident {

	private static final Clock CLOCK = Clock.systemUTC();

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	@Column(name = "id")
	private UUID id;

	@Column(name = "title", nullable = false, length = 255)
	private String title;

	@Column(name = "description", length = 1000)
	private String description;

	@ManyToOne(fetch = FetchType.LAZY, optional = true)
	@JoinColumn(name = "category_id", foreignKey = @ForeignKey(name = "fk_incident_category"))
	private Category category;

	/**
	 * Number of reports in the incident. Not updatable: only {@link IncidentRepository#addToReportCount} changes it,
	 * so that saving another change never overwrites the reports that joined in the meantime.
	 */
	@Column(name = "report_count", nullable = false, updatable = false)
	private int reportCount = 1;

	@Column(name = "location", nullable = false, columnDefinition = "geometry(Point, 4326)")
	private Point location;

	@Convert(converter = IncidentStatusConverter.class)
	@Column(name = "status_id", nullable = false)
	private IncidentStatus status = IncidentStatus.REPORTED;

	@Enumerated(EnumType.STRING)
	@Column(name = "priority", length = 10)
	private IncidentPriority priority;

	/** Ascending database-generated sort key; missing priorities sort last. */
	@Column(name = "priority_rank", insertable = false, updatable = false)
	private int priorityRank;

	/** Descending database-generated sort key; missing priorities sort last. */
	@Column(name = "priority_rank_desc", insertable = false, updatable = false)
	private int priorityRankDesc;

	@Column(name = "priority_justification", length = 1000)
	private String priorityJustification;

	/** Technician in charge. Null until the incident is assigned. */
	@ManyToOne(fetch = FetchType.LAZY, optional = true)
	@JoinColumn(name = "assignee_id", foreignKey = @ForeignKey(name = "fk_incident_assignee"))
	private User assignee;

	/** Optimistic locking: a stale write fails instead of overwriting another change. */
	@Version
	@Column(name = "version", nullable = false)
	private Integer version;

	@Column(name = "created_at", nullable = false, updatable = false, columnDefinition = "timestamptz")
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false, columnDefinition = "timestamptz")
	private Instant updatedAt;

	/** When it was resolved. Null in any other status. */
	@Column(name = "resolved_at", columnDefinition = "timestamptz")
	private Instant resolvedAt;

	/** Incident that received its reports. Null unless it is merged. A later merge of that one does not change it. */
	@Column(name = "merged_into_id")
	private UUID mergedIntoId;

	protected Incident() {
	}

	public Incident(String title, String description, Category category, Point location) {
		this.title = title;
		this.description = description;
		this.category = category;
		this.location = toWgs84(location);
	}

	@PrePersist
	void onCreate() {
		Instant now = now();
		this.createdAt = now;
		this.updatedAt = now;
	}

	@PreUpdate
	void onUpdate() {
		this.updatedAt = now();
	}

	public UUID getId() {
		return id;
	}

	public String getTitle() {
		return title;
	}

	public void setTitle(String title) {
		this.title = title;
	}

	public String getDescription() {
		return description;
	}

	public void setDescription(String description) {
		this.description = description;
	}

	public Category getCategory() {
		return category;
	}

	public void setCategory(Category category) {
		this.category = category;
	}

	public int getReportCount() {
		return reportCount;
	}

	public Point getLocation() {
		return location;
	}

	public void setLocation(Point location) {
		this.location = toWgs84(location);
	}

	public IncidentStatus getStatus() {
		return status;
	}

	public IncidentPriority getPriority() {
		return priority;
	}

	public int getPriorityRank() {
		return priorityRank;
	}

	public int getPriorityRankDesc() {
		return priorityRankDesc;
	}

	public String getPriorityJustification() {
		return priorityJustification;
	}

	public User getAssignee() {
		return assignee;
	}

	/** REPORTED to VALIDATED, optionally setting the priority. */
	public void validate(IncidentPriority priority, String justification) {
		requireStatus(IncidentStatus.REPORTED);
		this.status = IncidentStatus.VALIDATED;
		this.priority = priority;
		this.priorityJustification = justification;
	}

	/** REPORTED to REJECTED. Terminal. */
	public void reject() {
		requireStatus(IncidentStatus.REPORTED);
		this.status = IncidentStatus.REJECTED;
	}

	/** Fails with a conflict unless the incident still accepts reports. */
	public void requireOpen() {
		requireStatus(IncidentStatus.ACTIVE.toArray(IncidentStatus[]::new));
	}

	/** Fails with a conflict unless the incident can be assigned, so callers can check before looking up the technician. */
	public void requireAssignable() {
		requireStatus(IncidentStatus.VALIDATED);
	}

	/** VALIDATED to ASSIGNED. There is no reassignment. */
	public void assign(User technician) {
		requireStatus(IncidentStatus.VALIDATED);
		this.assignee = Objects.requireNonNull(technician, "technician must not be null");
		this.status = IncidentStatus.ASSIGNED;
	}

	/** ASSIGNED to IN_PROGRESS. */
	public void start() {
		requireStatus(IncidentStatus.ASSIGNED);
		this.status = IncidentStatus.IN_PROGRESS;
	}

	/** IN_PROGRESS to RESOLVED. Terminal. */
	public void resolve() {
		requireStatus(IncidentStatus.IN_PROGRESS);
		this.status = IncidentStatus.RESOLVED;
		this.resolvedAt = now();
	}

	/** REPORTED or VALIDATED to MERGED. Terminal. With a technician it cannot: there is no reassignment. */
	public void mergeInto(Incident target) {
		requireStatus(IncidentStatus.REPORTED, IncidentStatus.VALIDATED);
		target.requireOpen();
		this.status = IncidentStatus.MERGED;
		this.mergedIntoId = target.getId();
	}

	/** Replaces the priority and its justification on accepted, open work. The status does not change. */
	public void changePriority(IncidentPriority priority, String justification) {
		requireStatus(IncidentStatus.VALIDATED, IncidentStatus.ASSIGNED, IncidentStatus.IN_PROGRESS);
		this.priority = Objects.requireNonNull(priority, "priority must not be null");
		this.priorityJustification = justification;
	}

	private void requireStatus(IncidentStatus... allowed) {
		for (IncidentStatus candidate : allowed) {
			if (this.status == candidate) {
				return;
			}
		}
		throw new InvalidStatusTransitionException(this.id, this.status);
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

	public Instant getResolvedAt() {
		return resolvedAt;
	}

	public UUID getMergedIntoId() {
		return mergedIntoId;
	}

	private static Instant now() {
		return Instant.now(CLOCK).truncatedTo(ChronoUnit.MILLIS);
	}

	private static Point toWgs84(Point location) {
		Objects.requireNonNull(location, "location must not be null");
		if (location.getSRID() != 0 && location.getSRID() != 4326) {
			throw new IllegalArgumentException("Incident location must use SRID 4326");
		}
		location.setSRID(4326);
		return location;
	}

}
