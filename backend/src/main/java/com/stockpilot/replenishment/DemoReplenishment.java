package com.stockpilot.replenishment;

import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.stockpilot.forecasting.ForecastFinished;

/** In a demo sandbox, works out the first order suggestions as soon as its first forecast is done. */
@Component
class DemoReplenishment {

	private final ReplenishmentService service;
	private final JdbcClient jdbc;

	DemoReplenishment(ReplenishmentService service, JdbcClient jdbc) {
		this.service = service;
		this.jdbc = jdbc;
	}

	@EventListener
	void onForecastFinished(ForecastFinished event) {
		boolean demo = jdbc.sql("SELECT is_demo FROM organization WHERE id = :org")
			.param("org", event.organizationId())
			.query(Boolean.class)
			.optional()
			.orElse(false);
		if (demo) {
			service.calculateForDemo(event.organizationId(), event.startedBy());
		}
	}
}
