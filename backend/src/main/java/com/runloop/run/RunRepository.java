package com.runloop.run;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Database access for Run. Spring generates the implementation at startup;
 * JpaRepository supplies save, findById, delete, etc.
 */
public interface RunRepository extends JpaRepository<Run, UUID> {

	/** "My runs, newest first"; served by the runs_user_started_idx index (V3). */
	List<Run> findByUserIdOrderByStartedAtDesc(UUID userId);

	/**
	 * One run, only if it belongs to userId. The owner check is part of the query,
	 * so another user's run is simply "not found" (no IDOR).
	 */
	Optional<Run> findByIdAndUserId(UUID id, UUID userId);

	/**
	 * One page of a user's runs, without routes. The sort order comes from the Pageable.
	 * A Slice fetches size + 1 rows to know whether there is a next page: no COUNT query.
	 */
	Slice<RunSummary> findByUserId(UUID userId, Pageable pageable);

	/**
	 * Closed projection: Spring Data selects only these columns, so listing runs
	 * never loads a route (up to 20,000 points each).
	 */
	interface RunSummary {

		UUID getId();

		Instant getStartedAt();

		Instant getEndedAt();

		Double getDistanceM();

	}

}
