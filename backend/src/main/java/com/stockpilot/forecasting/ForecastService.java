package com.stockpilot.forecasting;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;

/**
 * Starts forecast runs. A run works in the background, one at a time on one thread, so a
 * request never waits for it; the screen polls for progress. Tests run it straight away instead.
 */
@Service
public class ForecastService {

	@Configuration
	static class Executors {

		@Bean
		@Qualifier("forecastExecutor")
		ThreadPoolTaskExecutor forecastExecutor() {
			ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
			executor.setCorePoolSize(1);
			executor.setMaxPoolSize(1);
			executor.setQueueCapacity(100);
			executor.setThreadNamePrefix("forecast-");
			return executor;
		}
	}

	private final JdbcClient jdbc;
	private final ForecastRunner runner;
	private final AuditLog audit;
	private final Executor executor;
	private final boolean async;

	ForecastService(JdbcClient jdbc, ForecastRunner runner, AuditLog audit,
			@Qualifier("forecastExecutor") Executor executor,
			@Value("${app.forecasting.async:true}") boolean async) {
		this.jdbc = jdbc;
		this.runner = runner;
		this.audit = audit;
		this.executor = executor;
		this.async = async;
	}

	@Transactional
	UUID start(CurrentMember member, String method, int horizonWeeks) {
		member.require(Permission.RUN_FORECASTS);
		return queue(member, method, horizonWeeks);
	}

	/** For demo sandboxes: forecasts with the usual settings once the sandbox is saved. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void startForDemo(CurrentMember member) {
		queue(member, "AUTO", 13);
	}

	private UUID queue(CurrentMember member, String method, int horizonWeeks) {
		UUID id = UUID.randomUUID();
		try {
			jdbc.sql("""
					INSERT INTO forecast_run (id, organization_id, method, horizon_weeks, history_until, status,
					    created_by, created_at)
					VALUES (:id, :org, :method, :horizon, :until, 'QUEUED', :user, now())
					""")
				.param("id", id)
				.param("org", member.organizationId())
				.param("method", method)
				.param("horizon", horizonWeeks)
				.param("until", runner.lastCompleteWeek(member.organizationId()))
				.param("user", member.userId())
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.conflict("run_in_progress",
					"A forecast is already running. Wait for it to finish before starting another.");
		}
		audit.record(member.organizationId(), member.userId(), "forecast.started", "forecast", id,
				Map.of("method", method, "horizonWeeks", horizonWeeks));
		// Only once the run row is saved can another thread see it.
		TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
			@Override
			public void afterCommit() {
				if (async) {
					executor.execute(() -> runner.run(id));
				}
				else {
					runner.run(id);
				}
			}
		});
		return id;
	}
}
