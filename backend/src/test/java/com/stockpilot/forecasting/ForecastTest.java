package com.stockpilot.forecasting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class ForecastTest extends IntegrationTest {

	Cookie owner;
	UUID org;
	UUID steady;
	UUID seasonal;
	UUID north;
	UUID batch;
	LocalDate lastWeek = LocalDate.now(java.time.ZoneOffset.UTC).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Foods", "Ada Owner", "ada@example.test");
		org = UUID.fromString(json(getAs(owner, "/api/v1/auth/me").andReturn(), "$.organization.id"));
		steady = UUID.fromString(json(postAs(owner, "/api/v1/products", "{\"sku\": \"STEADY\", \"name\": \"Steady\", \"unit\": \"CASE\"}").andReturn(), "$.id"));
		seasonal = UUID.fromString(json(postAs(owner, "/api/v1/products", "{\"sku\": \"SUMMER\", \"name\": \"Summer\", \"unit\": \"CASE\"}").andReturn(), "$.id"));
		postAs(owner, "/api/v1/products", "{\"sku\": \"NEW\", \"name\": \"New\", \"unit\": \"CASE\"}");
		north = UUID.fromString(json(postAs(owner, "/api/v1/warehouses", "{\"code\": \"NORTH\", \"name\": \"North\"}").andReturn(), "$.id"));
		UUID user = UUID.fromString(json(getAs(owner, "/api/v1/auth/me").andReturn(), "$.user.id"));
		batch = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO import_batch (id, organization_id, type, file_name, file_hash, content, row_count, headers,
				    status, created_by, created_at, committed_by, committed_at)
				VALUES (:id, :org, 'SALES', 't.csv', '\\x01', '', 0, '[]', 'COMMITTED', :u, now(), :u, now())
				""").param("id", batch).param("org", org).param("u", user).update();
		// 156 weeks: one steady product, one with a clean yearly pattern. Plus a sale this week,
		// which isn't complete yet and must be left out.
		for (int t = 0; t < 156; t++) {
			LocalDate week = lastWeek.minusWeeks(155 - t);
			sale(steady, week, 20);
			sale(seasonal, week, Math.round(100 + 40 * Math.sin(2 * Math.PI * t / 52)));
		}
		sale(steady, lastWeek.plusWeeks(1), 999);
	}

	void sale(UUID product, LocalDate week, long qty) {
		jdbc.sql("""
				INSERT INTO sales_transaction (id, organization_id, import_batch_id, product_id, warehouse_id, sold_on,
				    quantity, dedupe_key, created_at)
				VALUES (gen_random_uuid(), :org, :batch, :p, :w, :d, :q, gen_random_uuid()::text, now())
				""").param("org", org).param("batch", batch).param("p", product).param("w", north)
			.param("d", week.plusDays(2)).param("q", BigDecimal.valueOf(qty)).update();
	}

	String start(String method, int horizon) throws Exception {
		return json(postAs(owner, "/api/v1/forecasts", "{\"method\": \"%s\", \"horizonWeeks\": %d}".formatted(method, horizon))
			.andExpect(status().isCreated()).andReturn(), "$.id");
	}

	@Test
	void autoPicksTheBestTestedMethodForEachProductAndStoresItsForecast() throws Exception {
		String run = start("AUTO", 13);
		getAs(owner, "/api/v1/forecasts/" + run).andExpect(jsonPath("$.status").value("DONE"))
			.andExpect(jsonPath("$.seriesTotal").value(2))
			.andExpect(jsonPath("$.historyUntil").value(lastWeek.toString()));

		String summerId = json(getAs(owner, "/api/v1/forecasts/" + run + "/series?q=SUMMER").andReturn(), "$.items[0].id");
		getAs(owner, "/api/v1/forecasts/series/" + summerId).andExpect(status().isOk())
			.andExpect(jsonPath("$.method").value("HOLT_WINTERS"))
			.andExpect(jsonPath("$.historyWeeks").value(156))
			.andExpect(jsonPath("$.origins").value(8))
			.andExpect(jsonPath("$.forecast.length()").value(13))
			.andExpect(jsonPath("$.forecast[0].week").value(lastWeek.plusWeeks(1).toString()))
			.andExpect(jsonPath("$.candidates[*].method").value(hasItem("CROSTON")))
			.andExpect(jsonPath("$.backtest.length()").value(13))
			.andExpect(jsonPath("$.history.length()").value(104))
			.andExpect(jsonPath("$.lowConfidence").value(false));
		BigDecimal wape = new BigDecimal(json(getAs(owner, "/api/v1/forecasts/series/" + summerId).andReturn(), "$.wape"));
		assertThat(wape).isLessThan(new BigDecimal("0.05"));

		String steadyId = json(getAs(owner, "/api/v1/forecasts/" + run + "/series?q=STEADY").andReturn(), "$.items[0].id");
		// The unfinished week's 999 is ignored, so a steady 20 stays 20.
		getAs(owner, "/api/v1/forecasts/series/" + steadyId).andExpect(jsonPath("$.forecast[0].quantity").value("20.000"))
			.andExpect(jsonPath("$.wape").value("0.0000"));
		getAs(owner, "/api/v1/forecasts/latest?product=%s&warehouse=%s".formatted(steady, north))
			.andExpect(jsonPath("$.seriesId").value(steadyId));
	}

	@Test
	void aChosenMethodThatCannotApplySaysWhy() throws Exception {
		jdbc.sql("DELETE FROM sales_transaction WHERE sold_on < :d").param("d", lastWeek.minusWeeks(60)).update();
		String run = start("HOLT_WINTERS", 8);
		String id = json(getAs(owner, "/api/v1/forecasts/" + run + "/series?q=SUMMER").andReturn(), "$.items[0].id");
		getAs(owner, "/api/v1/forecasts/series/" + id).andExpect(jsonPath("$.method").isEmpty())
			.andExpect(jsonPath("$.note").value(containsString("two full years")))
			.andExpect(jsonPath("$.forecast.length()").value(0));
		getAs(owner, "/api/v1/forecasts/" + run).andExpect(jsonPath("$.withoutForecast").value(2));
	}

	@Test
	void onlyPlannersStartRunsAndOrganisationsStayApart() throws Exception {
		Cookie manager = addMember(owner, "In Ventory", "in@example.test", "INVENTORY_MANAGER");
		postAs(manager, "/api/v1/forecasts", "{\"method\": \"AUTO\", \"horizonWeeks\": 8}").andExpect(status().isForbidden());
		postAs(owner, "/api/v1/forecasts", "{\"method\": \"AUTO\", \"horizonWeeks\": 40}").andExpect(status().isBadRequest());
		String run = start("AUTO", 8);
		getAs(manager, "/api/v1/forecasts/" + run).andExpect(status().isOk()).andExpect(jsonPath("$.canStart").value(false));
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("forecast.started"));

		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/forecasts/" + run).andExpect(status().isNotFound());
		getAs(rival, "/api/v1/forecasts").andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	void onlyOneRunAtATime() throws Exception {
		jdbc.sql("""
				INSERT INTO forecast_run (id, organization_id, method, horizon_weeks, history_until, status, created_by, created_at)
				SELECT gen_random_uuid(), :org, 'AUTO', 8, :d, 'RUNNING', created_by, now() FROM import_batch WHERE id = :b
				""").param("org", org).param("d", lastWeek).param("b", batch).update();
		postAs(owner, "/api/v1/forecasts", "{\"method\": \"AUTO\", \"horizonWeeks\": 8}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("run_in_progress"));
	}
}
