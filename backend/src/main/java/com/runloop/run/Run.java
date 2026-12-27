package com.runloop.run;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Generated;
import org.locationtech.jts.geom.LineString;

/**
 * One recorded run (table runs, created by V3__create_runs.sql).
 * Flyway owns the table; Hibernate only validates that this class matches it.
 */
@Entity
@Table(name = "runs")
public class Run {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID) // Hibernate makes the UUID before insert
	private UUID id;

	// Plain id, no @ManyToOne: the DB foreign key guarantees the user exists, and loading
	// a list of runs never triggers one extra users query per run (the N+1 problem)
	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "started_at", nullable = false)
	private Instant startedAt;

	@Column(name = "ended_at", nullable = false)
	private Instant endedAt;

	// geometry(LineString, 4326): GPS coordinates, x = longitude, y = latitude
	@Column(nullable = false)
	private LineString route;

	// Computed by Postgres from route (metres on the Earth's surface); Hibernate never writes it.
	// Double, not double: null until Postgres has computed it, instead of a misleading 0.0.
	@Generated
	@Column(name = "distance_m", nullable = false, insertable = false, updatable = false)
	private Double distanceM;

	// Set by Postgres (DEFAULT now()); Hibernate never writes it, only reads it back after insert.
	@Generated
	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	/** Required by JPA; not for application code. */
	protected Run() {
	}

	public Run(UUID userId, Instant startedAt, Instant endedAt, LineString route) {
		this.userId = userId;
		this.startedAt = startedAt;
		this.endedAt = endedAt;
		this.route = route;
	}

	public UUID getId() {
		return id;
	}

	public UUID getUserId() {
		return userId;
	}

	public Instant getStartedAt() {
		return startedAt;
	}

	public Instant getEndedAt() {
		return endedAt;
	}

	public LineString getRoute() {
		return route;
	}

	public Double getDistanceM() {
		return distanceM;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

}
