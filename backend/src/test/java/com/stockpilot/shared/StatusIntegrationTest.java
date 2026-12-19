package com.stockpilot.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.stockpilot.IntegrationTest;

class StatusIntegrationTest extends IntegrationTest {

	@Test
	void statusReportsApiAndDatabase() throws Exception {
		mvc.perform(get("/api/v1/status"))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", "no-store"))
			.andExpect(jsonPath("$.api").value("UP"))
			.andExpect(jsonPath("$.database").value("UP"))
			.andExpect(jsonPath("$.version").value("0123456"))
			.andExpect(jsonPath("$.serverTime").isString());
	}

	@Test
	void migrationsAreApplied() {
		assertThat(jdbc.sql("select count(*) from pg_extension where extname = 'citext'").query(Integer.class).single())
			.isEqualTo(1);
	}

	@Test
	void healthAllowsOnlyTheWebAppOrigin() throws Exception {
		mvc.perform(get("/health").header("Origin", "https://web.example.test"))
			.andExpect(status().isOk())
			.andExpect(header().string("Access-Control-Allow-Origin", "https://web.example.test"));

		mvc.perform(get("/health").header("Origin", "https://evil.example.test")).andExpect(status().isForbidden());
	}

	@Test
	void apiGrantsNoCrossOriginAccess() throws Exception {
		mvc.perform(get("/api/v1/status").header("Origin", "https://web.example.test"))
			.andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
	}

	@Test
	void unknownPathReturnsProblemDetails() throws Exception {
		var session = register("Acme", "Ada Owner", "ada@example.test");
		mvc.perform(get("/api/v1/nope").cookie(session))
			.andExpect(status().isNotFound())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
	}
}
