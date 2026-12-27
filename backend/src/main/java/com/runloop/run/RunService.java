package com.runloop.run;

import java.time.Instant;
import java.util.UUID;
import org.hibernate.exception.ConstraintViolationException;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Recording runs: turns a GPS path into a LineString and saves it.
 * Knows nothing about JSON; RunController handles HTTP and validation.
 */
@Service
public class RunService {

	// Every route this factory builds is labelled SRID 4326 (WGS 84, GPS), as the runs.route column requires
	private static final GeometryFactory GPS = new GeometryFactory(new PrecisionModel(), 4326);

	private final RunRepository runRepository;

	public RunService(RunRepository runRepository) {
		this.runRepository = runRepository;
	}

	/**
	 * Saves a run for userId. path is in x = longitude, y = latitude order.
	 * Deliberately not @Transactional: saveAndFlush must send the INSERT inside the try,
	 * and flushing also reads back distance_m, which Postgres computes from the route.
	 */
	public Run record(UUID userId, Instant startedAt, Instant endedAt, Coordinate[] path) {
		LineString route = GPS.createLineString(path);
		try {
			return runRepository.saveAndFlush(new Run(userId, startedAt, endedAt, route));
		} catch (DataIntegrityViolationException e) {
			// The token is valid but its user was deleted: same answer as GET /api/me
			if (e.getCause() instanceof ConstraintViolationException cve
					&& "runs_user_id_fkey".equals(cve.getConstraintName())) {
				throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User no longer exists", e);
			}
			throw e;
		}
	}
}
