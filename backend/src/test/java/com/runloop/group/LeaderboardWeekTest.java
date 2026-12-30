package com.runloop.group;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.runloop.group.LeaderboardWeek.Range;
import com.runloop.group.LeaderboardWeek.Which;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/**
 * LeaderboardWeek alone: no Spring, no database. Every "now" is a frozen clock; expected
 * values are written as UTC instants. Chicago is UTC-6 in winter (CST), UTC-5 in summer (CDT).
 */
class LeaderboardWeekTest {

	private static final ZoneId CHICAGO = ZoneId.of("America/Chicago");

	private static Range week(String now, Which which) {
		return LeaderboardWeek.of(Clock.fixed(Instant.parse(now), ZoneOffset.UTC), CHICAGO, which);
	}

	private static Range range(String start, String end) {
		return new Range(Instant.parse(start), Instant.parse(end));
	}

	@Test
	void midweekIsInTheWeekStartingThatMonday() {
		// Wed 2026-12-30 12:00 CST
		assertEquals(range("2026-12-28T06:00:00Z", "2027-01-04T06:00:00Z"),
				week("2026-12-30T18:00:00Z", Which.CURRENT));
	}

	@Test
	void previousIsTheWeekBefore() {
		assertEquals(range("2026-12-21T06:00:00Z", "2026-12-28T06:00:00Z"),
				week("2026-12-30T18:00:00Z", Which.PREVIOUS));
	}

	@Test
	void mondayMidnightStartsTheNewWeek() {
		// Exactly Mon 2026-12-28 00:00 CST: start is inclusive
		assertEquals(range("2026-12-28T06:00:00Z", "2027-01-04T06:00:00Z"),
				week("2026-12-28T06:00:00Z", Which.CURRENT));
	}

	@Test
	void lastMillisecondOfSundayIsStillTheOldWeek() {
		// Sun 2026-12-27 23:59:59.999 CST: end is exclusive
		assertEquals(range("2026-12-21T06:00:00Z", "2026-12-28T06:00:00Z"),
				week("2026-12-28T05:59:59.999Z", Which.CURRENT));
	}

	@Test
	void mondayInUtcButSundayInChicagoIsTheOldWeek() {
		// Mon 03:00 UTC is Sun 21:00 in Chicago: the zone decides, not UTC
		assertEquals(range("2026-12-21T06:00:00Z", "2026-12-28T06:00:00Z"),
				week("2026-12-28T03:00:00Z", Which.CURRENT));
	}

	@Test
	void clockZoneIsIgnored() {
		// Same instant as midweekIsInTheWeekStartingThatMonday, clock in Tokyo (already Thursday there)
		Clock tokyo = Clock.fixed(Instant.parse("2026-12-30T18:00:00Z"), ZoneId.of("Asia/Tokyo"));
		assertEquals(range("2026-12-28T06:00:00Z", "2027-01-04T06:00:00Z"),
				LeaderboardWeek.of(tokyo, CHICAGO, Which.CURRENT));
	}

	@Test
	void springForwardWeekIs167Hours() {
		// DST starts Sun 2026-03-08: Monday 00:00 is CST at the start, CDT at the end
		Range r = week("2026-03-04T18:00:00Z", Which.CURRENT);
		assertEquals(range("2026-03-02T06:00:00Z", "2026-03-09T05:00:00Z"), r);
		assertEquals(Duration.ofHours(167), Duration.between(r.start(), r.end()));
	}

	@Test
	void fallBackWeekIs169Hours() {
		// DST ends Sun 2026-11-01: Monday 00:00 is CDT at the start, CST at the end
		Range r = week("2026-10-28T18:00:00Z", Which.CURRENT);
		assertEquals(range("2026-10-26T05:00:00Z", "2026-11-02T06:00:00Z"), r);
		assertEquals(Duration.ofHours(169), Duration.between(r.start(), r.end()));
	}

	@Test
	void previousAcrossDstChange() {
		// Mon 2026-03-09 12:00 CDT; last week started in CST
		assertEquals(range("2026-03-02T06:00:00Z", "2026-03-09T05:00:00Z"),
				week("2026-03-09T17:00:00Z", Which.PREVIOUS));
	}
}
