package com.stockpilot.shared;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Says only that the process is up. It must not touch the database: the host calls it
 * every few seconds, which would stop the free database from ever going to sleep.
 */
@RestController
class HealthController {

	@GetMapping("/health")
	Map<String, String> health() {
		return Map.of("status", "UP");
	}
}
