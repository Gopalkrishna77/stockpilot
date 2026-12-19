package com.stockpilot.shared;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public status used by the web app's start-up screen. It must not reveal internals. */
@RestController
class StatusController {

	private static final Logger log = LoggerFactory.getLogger(StatusController.class);

	record Features(boolean registration, boolean demo, int demoLifetimeHours) {
	}

	record StatusResponse(String api, String database, String version, Instant serverTime, Features features) {
	}

	private final JdbcClient jdbc;
	private final String version;
	private final Features features;

	StatusController(JdbcClient jdbc, @Value("${app.version}") String version,
			@Value("${app.registration-enabled}") boolean registration, @Value("${app.demo.enabled}") boolean demo,
			@Value("${app.demo.lifetime-hours}") int demoLifetimeHours) {
		this.jdbc = jdbc;
		this.features = new Features(registration, demo, demoLifetimeHours);
		this.version = version.length() > 7 ? version.substring(0, 7) : version;
	}

	@GetMapping("/api/v1/status")
	ResponseEntity<StatusResponse> status() {
		boolean databaseUp = databaseResponds();
		return ResponseEntity.status(databaseUp ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE)
			.cacheControl(CacheControl.noStore())
			.body(new StatusResponse("UP", databaseUp ? "UP" : "DOWN", version, Instant.now(), features));
	}

	private boolean databaseResponds() {
		try {
			return jdbc.sql("select 1").query(Integer.class).single() == 1;
		}
		catch (DataAccessException ex) {
			log.warn("Database status check failed", ex);
			return false;
		}
	}
}
