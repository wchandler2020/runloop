package com.runloop.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The application's source of "now". Code that depends on the current time takes a Clock
 * instead of calling Instant.now(), so tests can pass Clock.fixed(...) and freeze time.
 *
 * UTC on purpose: the Clock supplies only the instant. Any zone that matters (such as
 * leaderboard.time-zone) is configured explicitly, never taken from the server.
 */
@Configuration
public class ClockConfig {

	@Bean
	public Clock clock() {
		return Clock.systemUTC();
	}
}
