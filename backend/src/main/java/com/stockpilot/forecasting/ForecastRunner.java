package com.stockpilot.forecasting;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.stockpilot.forecasting.Methods.Kind;

import tools.jackson.databind.json.JsonMapper;

/**
 * Carries out a forecast run: builds weekly demand from sales history and forecasts every
 * product and warehouse that has any, saving results in small batches so progress shows.
 */
@Component
class ForecastRunner {

	private static final Logger log = LoggerFactory.getLogger(ForecastRunner.class);

	private static final int BATCH = 20;

	/** Weekly demand for one product in one warehouse, oldest week first. */
	record Series(UUID productId, UUID warehouseId, LocalDate firstWeek, double[] demand) {
	}

	private final JdbcClient jdbc;
	private final NamedParameterJdbcTemplate batch;
	private final TransactionTemplate transactions;
	private final JsonMapper json;
	private final org.springframework.context.ApplicationEventPublisher events;

	ForecastRunner(JdbcClient jdbc, NamedParameterJdbcTemplate batch,
			org.springframework.transaction.PlatformTransactionManager transactionManager, JsonMapper json,
			org.springframework.context.ApplicationEventPublisher events) {
		this.events = events;
		this.jdbc = jdbc;
		this.batch = batch;
		// Always a fresh transaction: a run may start straight after another transaction commits,
		// when joining that one would mean writing into a transaction that is already finished.
		this.transactions = new TransactionTemplate(transactionManager);
		this.transactions.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.json = json;
	}

	/** The Monday that starts the last complete week, in the organisation's time zone. */
	LocalDate lastCompleteWeek(UUID organizationId) {
		String zone = jdbc.sql("SELECT time_zone FROM organization WHERE id = :org")
			.param("org", organizationId)
			.query(String.class)
			.single();
		return LocalDate.now(ZoneId.of(zone)).with(TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).minusWeeks(1);
	}

	/**
	 * Weekly demand (sold minus returned) for every product and warehouse with sales, from each
	 * one's first sale week to {@code until}. Weeks without sales are zero.
	 */
	List<Series> demand(UUID organizationId, LocalDate until, UUID onlyProduct) {
		Map<String, Map<LocalDate, Double>> weekly = new LinkedHashMap<>();
		jdbc.sql("""
				SELECT s.product_id, s.warehouse_id, date_trunc('week', s.sold_on)::date AS week,
				       sum(s.quantity - s.returned) AS demand
				FROM sales_transaction s JOIN product p ON p.id = s.product_id
				WHERE s.organization_id = :org AND p.archived_at IS NULL AND s.sold_on < :end
				  AND (CAST(:product AS uuid) IS NULL OR s.product_id = :product)
				GROUP BY s.product_id, s.warehouse_id, week
				ORDER BY s.product_id, s.warehouse_id, week
				""")
			.param("org", organizationId)
			.param("end", until.plusWeeks(1))
			.param("product", onlyProduct)
			.query((rs, n) -> weekly.computeIfAbsent(rs.getObject(1, UUID.class) + "|" + rs.getObject(2, UUID.class),
					k -> new LinkedHashMap<>())
				.put(rs.getObject(3, LocalDate.class), Math.max(0, rs.getDouble(4))))
			.list();
		List<Series> series = new ArrayList<>();
		for (var e : weekly.entrySet()) {
			String[] ids = e.getKey().split("\\|");
			LocalDate first = e.getValue().keySet().iterator().next();
			int weeks = (int) ChronoUnit.WEEKS.between(first, until) + 1;
			double[] demand = new double[weeks];
			e.getValue().forEach((week, qty) -> demand[(int) ChronoUnit.WEEKS.between(first, week)] = qty);
			series.add(new Series(UUID.fromString(ids[0]), UUID.fromString(ids[1]), first, demand));
		}
		return series;
	}

	void run(UUID runId) {
		try {
			Map<String, Object> run = jdbc.sql("""
					SELECT organization_id, method, horizon_weeks, history_until FROM forecast_run WHERE id = :id
					""").param("id", runId).query().singleRow();
			UUID org = (UUID) run.get("organization_id");
			int h = (Integer) run.get("horizon_weeks");
			LocalDate until = ((java.sql.Date) run.get("history_until")).toLocalDate();
			Kind requested = "AUTO".equals(run.get("method")) ? null : Kind.valueOf((String) run.get("method"));
			List<Series> all = demand(org, until, null);
			transactions.executeWithoutResult(s -> jdbc.sql("""
					UPDATE forecast_run SET status = 'RUNNING', series_total = :total WHERE id = :id
					""").param("total", all.size()).param("id", runId).update());
			for (int from = 0; from < all.size(); from += BATCH) {
				List<Series> part = all.subList(from, Math.min(all.size(), from + BATCH));
				int done = from + part.size();
				transactions.executeWithoutResult(s -> {
					for (Series series : part) {
						save(org, runId, series, until, h, ForecastEngine.forecast(series.demand(), h, requested));
					}
					jdbc.sql("UPDATE forecast_run SET series_done = :done WHERE id = :id")
						.param("done", done)
						.param("id", runId)
						.update();
				});
			}
			transactions.executeWithoutResult(s -> jdbc.sql("""
					UPDATE forecast_run SET status = 'DONE', finished_at = now() WHERE id = :id
					""").param("id", runId).update());
			UUID startedBy = jdbc.sql("SELECT created_by FROM forecast_run WHERE id = :id").param("id", runId)
				.query(UUID.class)
				.single();
			try {
				events.publishEvent(new ForecastFinished(org, runId, startedBy));
			}
			catch (RuntimeException ex) {
				// The forecast itself is saved; a listener failing must not mark it as failed.
				log.warn("A listener failed after forecast run {}", runId, ex);
			}
		}
		catch (RuntimeException ex) {
			log.error("Forecast run {} failed", runId, ex);
			transactions.executeWithoutResult(s -> jdbc.sql("""
					UPDATE forecast_run SET status = 'FAILED', finished_at = now(),
					       error = 'Something went wrong while forecasting. Please start the run again.'
					WHERE id = :id
					""").param("id", runId).update());
		}
	}

	private void save(UUID org, UUID runId, Series series, LocalDate until, int h, ForecastEngine.Result r) {
		UUID id = UUID.randomUUID();
		ForecastEngine.Metrics m = r.metrics();
		List<Map<String, Object>> candidates = r.candidates().stream().map(c -> {
			Map<String, Object> map = new LinkedHashMap<>();
			map.put("method", c.method());
			map.put("applies", c.applies());
			map.put("reason", c.reason());
			if (c.metrics() != null) {
				map.put("mae", round(c.metrics().mae()));
				map.put("rmse", round(c.metrics().rmse()));
				map.put("wape", c.metrics().wape() == null ? null : round(c.metrics().wape()));
				map.put("bias", c.metrics().bias() == null ? null : round(c.metrics().bias()));
			}
			return map;
		}).toList();
		List<Map<String, Object>> backtest = r.backtest().stream().map(p -> {
			Map<String, Object> map = new LinkedHashMap<>();
			map.put("week", series.firstWeek().plusWeeks(p.week()).toString());
			map.put("forecast", round(p.forecast()));
			map.put("actual", round(p.actual()));
			return map;
		}).toList();
		jdbc.sql("""
				INSERT INTO forecast_series (id, organization_id, run_id, product_id, warehouse_id, method, parameters,
				    history_weeks, zero_weeks, low_confidence, note, mae, rmse, wape, bias, origins, candidates, backtest)
				VALUES (:id, :org, :run, :product, :warehouse, :method, CAST(:parameters AS jsonb), :weeks, :zeros, :low,
				    :note, :mae, :rmse, :wape, :bias, :origins, CAST(:candidates AS jsonb), CAST(:backtest AS jsonb))
				""")
			.param("id", id)
			.param("org", org)
			.param("run", runId)
			.param("product", series.productId())
			.param("warehouse", series.warehouseId())
			.param("method", r.method() == null ? null : r.method().name())
			.param("parameters", json.writeValueAsString(r.parameters()))
			.param("weeks", series.demand().length)
			.param("zeros", r.zeroWeeks())
			.param("low", r.lowConfidence())
			.param("note", r.note())
			.param("mae", m == null ? null : BigDecimal.valueOf(m.mae()).setScale(4, RoundingMode.HALF_UP))
			.param("rmse", m == null ? null : BigDecimal.valueOf(m.rmse()).setScale(4, RoundingMode.HALF_UP))
			.param("wape", m == null || m.wape() == null ? null : BigDecimal.valueOf(m.wape()).setScale(4, RoundingMode.HALF_UP))
			.param("bias", m == null || m.bias() == null ? null : BigDecimal.valueOf(m.bias()).setScale(4, RoundingMode.HALF_UP))
			.param("origins", m == null ? 0 : m.origins())
			.param("candidates", json.writeValueAsString(candidates))
			.param("backtest", json.writeValueAsString(backtest))
			.update();
		List<MapSqlParameterSource> values = new ArrayList<>();
		for (int k = 0; k < r.forecast().length; k++) {
			BigDecimal q = quantity(r.forecast()[k]);
			BigDecimal low = quantity(r.low()[k]).min(q);
			BigDecimal high = quantity(r.high()[k]).max(q);
			values.add(new MapSqlParameterSource().addValue("series", id)
				.addValue("week", until.plusWeeks(k + 1))
				.addValue("quantity", q)
				.addValue("low", low)
				.addValue("high", high));
		}
		batch.batchUpdate("""
				INSERT INTO forecast_value (series_id, week_start, quantity, low, high)
				VALUES (:series, :week, :quantity, :low, :high)
				""", values.toArray(MapSqlParameterSource[]::new));
	}

	/** A run that was in progress when the server stopped would otherwise show as running for ever. */
	@EventListener(ApplicationReadyEvent.class)
	void failInterruptedRuns() {
		int stuck = jdbc.sql("""
				UPDATE forecast_run SET status = 'FAILED', finished_at = now(),
				       error = 'The server restarted during this run. Please start it again.'
				WHERE status IN ('QUEUED', 'RUNNING')
				""").update();
		if (stuck > 0) {
			log.warn("Marked {} interrupted forecast runs as failed", stuck);
		}
	}

	private static double round(double v) {
		return Math.round(v * 1000) / 1000.0;
	}

	private static BigDecimal quantity(double v) {
		return BigDecimal.valueOf(Math.max(0, v)).setScale(3, RoundingMode.HALF_UP);
	}
}
