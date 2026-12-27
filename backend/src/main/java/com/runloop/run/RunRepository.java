package com.runloop.run;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Database access for Run. Spring generates the implementation at startup;
 * JpaRepository supplies save, findById, delete, etc.
 */
public interface RunRepository extends JpaRepository<Run, UUID> {

	/** "My runs, newest first"; served by the runs_user_started_idx index (V3). */
	List<Run> findByUserIdOrderByStartedAtDesc(UUID userId);

}
