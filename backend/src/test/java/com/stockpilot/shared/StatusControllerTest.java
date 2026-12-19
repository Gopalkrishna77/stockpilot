package com.stockpilot.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;

class StatusControllerTest {

	@Test
	void reportsServiceUnavailableWhenDatabaseFails() {
		JdbcClient jdbc = mock(JdbcClient.class);
		when(jdbc.sql(anyString())).thenThrow(new DataAccessResourceFailureException("connection refused"));

		var response = new StatusController(jdbc, "dev", false, true, 6).status();

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
		assertThat(response.getBody().database()).isEqualTo("DOWN");
		assertThat(response.getBody().version()).isEqualTo("dev");
		assertThat(response.getBody().features().demoLifetimeHours()).isEqualTo(6);
	}
}
