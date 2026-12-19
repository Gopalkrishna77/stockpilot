package com.stockpilot.forecasting;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.PageResponse;
import com.stockpilot.shared.Text;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Forecast runs and their results. Everyone can read them; RUN_FORECASTS starts one. */
@RestController
class ForecastController {

	record StartRequest(
			@NotNull @Pattern(regexp = "AUTO|MOVING_AVERAGE|SES|HOLT_WINTERS|CROSTON", message = "Choose a method from the list.") String method,
			@NotNull(message = "Choose how many weeks to forecast.") @Min(value = 1, message = "Use 1 to 26 weeks.") @Max(value = 26, message = "Use 1 to 26 weeks.") Integer horizonWeeks) {
	}

	record MethodCount(String method, long series) {
	}

	record RunView(UUID id, String method, int horizonWeeks, LocalDate historyUntil, String status, int seriesTotal,
			int seriesDone, String error, String createdBy, Instant createdAt, Instant finishedAt,
			BigDecimal medianWape, long lowConfidence, long withoutForecast, List<MethodCount> methods,
			boolean canStart) {
	}

	record SeriesRow(UUID id, UUID productId, String sku, String productName, String unit, String warehouseCode,
			String method, BigDecimal wape, BigDecimal bias, boolean lowConfidence, BigDecimal nextFourWeeks,
			BigDecimal horizonTotal, int historyWeeks, String note) {
	}

	record Week(LocalDate week, BigDecimal quantity) {
	}

	record ForecastWeek(LocalDate week, BigDecimal quantity, BigDecimal low, BigDecimal high) {
	}

	record SeriesDetail(UUID id, UUID runId, String runMethod, int horizonWeeks, LocalDate historyUntil,
			Instant createdAt, UUID productId, String sku, String productName, String unit, UUID warehouseId,
			String warehouseCode, String warehouseName, String method, Map<String, Object> parameters,
			int historyWeeks, int zeroWeeks, boolean lowConfidence, String note, BigDecimal mae, BigDecimal rmse,
			BigDecimal wape, BigDecimal bias, int origins, List<Map<String, Object>> candidates,
			List<Map<String, Object>> backtest, List<Week> history, List<ForecastWeek> forecast) {
	}

	private final ForecastService forecasts;
	private final ForecastRunner runner;
	private final JdbcClient jdbc;
	private final JsonMapper json;

	ForecastController(ForecastService forecasts, ForecastRunner runner, JdbcClient jdbc, JsonMapper json) {
		this.forecasts = forecasts;
		this.runner = runner;
		this.jdbc = jdbc;
		this.json = json;
	}

	@GetMapping("/api/v1/forecasts")
	List<RunView> runs(CurrentMember member) {
		return jdbc.sql("SELECT id FROM forecast_run WHERE organization_id = :org ORDER BY created_at DESC LIMIT 30")
			.param("org", member.organizationId())
			.query(UUID.class)
			.list()
			.stream()
			.map(id -> run(member, id))
			.toList();
	}

	@PostMapping("/api/v1/forecasts")
	@ResponseStatus(HttpStatus.CREATED)
	RunView start(CurrentMember member, @Valid @RequestBody StartRequest body) {
		return run(member, forecasts.start(member, body.method(), body.horizonWeeks()));
	}

	@GetMapping("/api/v1/forecasts/{id}")
	RunView get(CurrentMember member, @PathVariable UUID id) {
		return run(member, id);
	}

	@GetMapping("/api/v1/forecasts/{id}/series")
	PageResponse<SeriesRow> series(CurrentMember member, @PathVariable UUID id,
			@RequestParam(defaultValue = "") String q, @RequestParam(required = false) UUID warehouse,
			@RequestParam(defaultValue = "false") boolean lowConfidence, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size) {
		run(member, id);
		int limit = Math.clamp(size, 1, 100);
		String where = """
				FROM forecast_series s
				JOIN product p ON p.id = s.product_id
				JOIN warehouse w ON w.id = s.warehouse_id
				WHERE s.run_id = :run
				  AND (CAST(:warehouse AS uuid) IS NULL OR s.warehouse_id = :warehouse)
				  AND (:low = false OR s.low_confidence)
				  AND (:pattern = '%%' OR lower(p.sku) LIKE :pattern ESCAPE '\\' OR lower(p.name) LIKE :pattern ESCAPE '\\')
				""";
		long total = jdbc.sql("SELECT count(*) " + where)
			.param("run", id)
			.param("warehouse", warehouse)
			.param("low", lowConfidence)
			.param("pattern", Text.likePattern(q))
			.query(Long.class)
			.single();
		List<SeriesRow> items = jdbc.sql("""
				SELECT s.id, s.product_id, p.sku, p.name, p.unit, w.code, s.method, s.wape, s.bias, s.low_confidence,
				       s.history_weeks, s.note,
				       (SELECT coalesce(sum(v.quantity), 0) FROM (SELECT quantity FROM forecast_value
				            WHERE series_id = s.id ORDER BY week_start LIMIT 4) v) AS next_four,
				       (SELECT coalesce(sum(quantity), 0) FROM forecast_value WHERE series_id = s.id) AS horizon_total
				""" + where + " ORDER BY lower(p.sku), w.code LIMIT :limit OFFSET :offset")
			.param("run", id)
			.param("warehouse", warehouse)
			.param("low", lowConfidence)
			.param("pattern", Text.likePattern(q))
			.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> new SeriesRow(rs.getObject("id", UUID.class), rs.getObject("product_id", UUID.class),
					rs.getString("sku"), rs.getString("name"), rs.getString("unit"), rs.getString("code"),
					rs.getString("method"), rs.getBigDecimal("wape"), rs.getBigDecimal("bias"),
					rs.getBoolean("low_confidence"), rs.getBigDecimal("next_four"), rs.getBigDecimal("horizon_total"),
					rs.getInt("history_weeks"), rs.getString("note")))
			.list();
		return new PageResponse<>(items, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit));
	}

	/** The latest finished forecast for one product in one warehouse, if any. */
	@GetMapping("/api/v1/forecasts/latest")
	Map<String, UUID> latest(CurrentMember member, @RequestParam UUID product, @RequestParam UUID warehouse) {
		return jdbc.sql("""
				SELECT s.id FROM forecast_series s JOIN forecast_run r ON r.id = s.run_id
				WHERE s.organization_id = :org AND s.product_id = :product AND s.warehouse_id = :warehouse
				  AND r.status = 'DONE'
				ORDER BY r.created_at DESC LIMIT 1
				""")
			.param("org", member.organizationId())
			.param("product", product)
			.param("warehouse", warehouse)
			.query(UUID.class)
			.optional()
			.map(id -> Map.of("seriesId", id))
			.orElse(Map.of());
	}

	@GetMapping("/api/v1/forecasts/series/{seriesId}")
	SeriesDetail detail(CurrentMember member, @PathVariable UUID seriesId) {
		Map<String, Object> s = jdbc.sql("""
				SELECT s.*, r.method AS run_method, r.horizon_weeks, r.history_until, r.created_at AS run_created_at,
				       p.sku, p.name AS product_name, p.unit, w.code, w.name AS warehouse_name
				FROM forecast_series s
				JOIN forecast_run r ON r.id = s.run_id
				JOIN product p ON p.id = s.product_id
				JOIN warehouse w ON w.id = s.warehouse_id
				WHERE s.id = :id AND s.organization_id = :org
				""")
			.param("id", seriesId)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Forecast"));
		LocalDate until = ((java.sql.Date) s.get("history_until")).toLocalDate();
		UUID productId = (UUID) s.get("product_id");
		UUID warehouseId = (UUID) s.get("warehouse_id");
		// Actual weekly demand for the last two years up to the run, and any weeks sold since.
		List<Week> history = new ArrayList<>();
		LocalDate today = runner.lastCompleteWeek(member.organizationId());
		runner.demand(member.organizationId(), today, productId)
			.stream()
			.filter(x -> x.warehouseId().equals(warehouseId))
			.findFirst()
			.ifPresent(x -> {
				for (int i = Math.max(0, x.demand().length - 104); i < x.demand().length; i++) {
					history.add(new Week(x.firstWeek().plusWeeks(i), BigDecimal.valueOf(x.demand()[i]).setScale(3)));
				}
			});
		List<ForecastWeek> forecast = jdbc.sql("""
				SELECT week_start, quantity, low, high FROM forecast_value WHERE series_id = :id ORDER BY week_start
				""")
			.param("id", seriesId)
			.query((rs, n) -> new ForecastWeek(rs.getObject(1, LocalDate.class), rs.getBigDecimal(2), rs.getBigDecimal(3),
					rs.getBigDecimal(4)))
			.list();
		return new SeriesDetail(seriesId, (UUID) s.get("run_id"), (String) s.get("run_method"),
				(Integer) s.get("horizon_weeks"), until, ((java.sql.Timestamp) s.get("run_created_at")).toInstant(),
				productId, (String) s.get("sku"), (String) s.get("product_name"), (String) s.get("unit"), warehouseId,
				(String) s.get("code"), (String) s.get("warehouse_name"), (String) s.get("method"),
				json.readValue(s.get("parameters").toString(), new TypeReference<Map<String, Object>>() {
				}), (Integer) s.get("history_weeks"), (Integer) s.get("zero_weeks"), (Boolean) s.get("low_confidence"),
				(String) s.get("note"), (BigDecimal) s.get("mae"), (BigDecimal) s.get("rmse"),
				(BigDecimal) s.get("wape"), (BigDecimal) s.get("bias"), (Integer) s.get("origins"),
				json.readValue(s.get("candidates").toString(), new TypeReference<List<Map<String, Object>>>() {
				}), json.readValue(s.get("backtest").toString(), new TypeReference<List<Map<String, Object>>>() {
				}), history, forecast);
	}

	private RunView run(CurrentMember member, UUID id) {
		Map<String, Object> r = jdbc.sql("""
				SELECT r.*, u.full_name,
				       (SELECT percentile_cont(0.5) WITHIN GROUP (ORDER BY s.wape) FROM forecast_series s
				        WHERE s.run_id = r.id AND s.wape IS NOT NULL) AS median_wape,
				       (SELECT count(*) FROM forecast_series s WHERE s.run_id = r.id AND s.low_confidence AND s.method IS NOT NULL) AS low,
				       (SELECT count(*) FROM forecast_series s WHERE s.run_id = r.id AND s.method IS NULL) AS without
				FROM forecast_run r JOIN app_user u ON u.id = r.created_by
				WHERE r.id = :id AND r.organization_id = :org
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Forecast"));
		List<MethodCount> methods = jdbc.sql("""
				SELECT method, count(*) FROM forecast_series WHERE run_id = :id AND method IS NOT NULL
				GROUP BY method ORDER BY count(*) DESC
				""").param("id", id).query((rs, n) -> new MethodCount(rs.getString(1), rs.getLong(2))).list();
		Object median = r.get("median_wape");
		return new RunView(id, (String) r.get("method"), (Integer) r.get("horizon_weeks"),
				((java.sql.Date) r.get("history_until")).toLocalDate(), (String) r.get("status"),
				(Integer) r.get("series_total"), (Integer) r.get("series_done"), (String) r.get("error"),
				(String) r.get("full_name"), ((java.sql.Timestamp) r.get("created_at")).toInstant(),
				r.get("finished_at") == null ? null : ((java.sql.Timestamp) r.get("finished_at")).toInstant(),
				median == null ? null : BigDecimal.valueOf(((Number) median).doubleValue()).setScale(4, java.math.RoundingMode.HALF_UP), (Long) r.get("low"),
				(Long) r.get("without"), methods, member.can(Permission.RUN_FORECASTS));
	}
}
