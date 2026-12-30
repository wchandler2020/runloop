package com.runloop.group;

import java.time.*;
import java.time.temporal.TemporalAdjusters;

/**
 * Leaderboard weeks: Monday 00:00 to the next Monday 00:00, local time in one zone.
 * Pure date arithmetic, no Spring and no database, so it is tested on its own.
 */
public final class LeaderboardWeek {

	private LeaderboardWeek() {
	}

	/** Which week the caller asked for (?week=current|previous). */
	public enum Which {
		CURRENT, PREVIOUS
	}

	/**
	 * A half-open time range [start, end): a run counts if start <= started_at < end.
	 * Half-open, so a run at exactly Monday 00:00 belongs to one week only.
	 */
	public record Range(Instant start, Instant end) {
	}

	/**
	 * The week containing clock.instant() (CURRENT), or the week before it (PREVIOUS), with
	 * Monday 00:00 measured in zone. The clock's own zone is ignored: only its instant is used.
	 */
	public static Range of(Clock clock, ZoneId zone, Which which) {
		LocalDate today = Instant.now(clock).atZone(zone).toLocalDate();
		LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		if (which == Which.PREVIOUS) {
			monday = monday.minusWeeks(1);
		}
		Instant start = monday.atStartOfDay(zone).toInstant();
		Instant end = monday.plusWeeks(1).atStartOfDay(zone).toInstant();
		return new Range(start, end);
	}
}
