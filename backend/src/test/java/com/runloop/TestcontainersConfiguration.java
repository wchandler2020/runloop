package com.runloop;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Gives tests their own throwaway PostGIS database.
 * Same image as compose.yaml, so Flyway migrations run against the real thing.
 * @ServiceConnection makes Spring use this container's URL/user/password
 * instead of the spring.datasource.* values in application.properties.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestcontainersConfiguration {

	@Bean
	@ServiceConnection
	PostgreSQLContainer postgisContainer() {
		// postgis/postgis is a Postgres image with PostGIS added; tell Testcontainers that's OK
		return new PostgreSQLContainer(
				DockerImageName.parse("postgis/postgis:17-3.5").asCompatibleSubstituteFor("postgres"));
	}

}
