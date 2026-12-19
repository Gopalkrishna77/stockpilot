package com.stockpilot.analytics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class AnalyticsTest extends IntegrationTest {

	Cookie owner;
	UUID org;
	UUID ownerId;
	String water;
	String rice;
	String gum;
	String north;
	String south;
	String supplier;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Foods", "Ada Owner", "ada@example.test");
		org = UUID.fromString(json(getAs(owner, "/api/v1/auth/me").andReturn(), "$.organization.id"));
		ownerId = UUID.fromString(json(getAs(owner, "/api/v1/auth/me").andReturn(), "$.user.id"));
		String drinks = json(postAs(owner, "/api/v1/categories", "{\"name\": \"Drinks\"}").andReturn(), "$.id");
		water = json(postAs(owner, "/api/v1/products", """
				{"sku": "BEV-001", "name": "Water", "unit": "CASE", "categoryId": "%s"}
				""".formatted(drinks)).andReturn(), "$.id");
		rice = json(postAs(owner, "/api/v1/products", "{\"sku\": \"PAN-001\", \"name\": \"Rice\", \"unit\": \"KG\"}").andReturn(), "$.id");
		gum = json(postAs(owner, "/api/v1/products", "{\"sku\": \"SNK-009\", \"name\": \"=HYPERLINK(\\\"x\\\")\", \"unit\": \"EACH\"}").andReturn(), "$.id");
		north = json(postAs(owner, "/api/v1/warehouses", "{\"code\": \"NORTH\", \"name\": \"North\"}").andReturn(), "$.id");
		south = json(postAs(owner, "/api/v1/warehouses", "{\"code\": \"SOUTH\", \"name\": \"South\"}").andReturn(), "$.id");
		supplier = json(postAs(owner, "/api/v1/suppliers", "{\"name\": \"Riverbend\", \"defaultLeadTimeDays\": 5}").andReturn(), "$.id");
		putAs(owner, "/api/v1/suppliers/%s/products/%s".formatted(supplier, water), """
				{"minOrderQty": "10", "orderMultiple": "5", "unitPrice": "6.10", "preferred": true}
				""").andExpect(status().isOk());
		receive(water, north, "14", "6");
		receive(rice, north, "1000", "1.2");
		receive(gum, north, "50", "2");
		UUID run = forecastRun();
		series(run, water, north, 28, "0.10");
		series(run, water, south, 14, "0.30");
		series(run, rice, north, 35, "0.20");
	}

	void receive(String product, String warehouse, String qty, String cost) throws Exception {
		postAs(owner, "/api/v1/inventory/receipts", """
				{"productId": "%s", "warehouseId": "%s", "quantity": "%s", "unitCost": "%s", "idempotencyKey": "%s"}
				""".formatted(product, warehouse, qty, cost, UUID.randomUUID())).andExpect(status().isCreated());
	}

	@Test
	void theOverviewAddsUpByHand() throws Exception {
		getAs(owner, "/api/v1/analytics/overview")
			// 14 × 6 + 1000 × 1.20 + 50 × 2
			.andExpect(jsonPath("$.stockValue").value("1384.00"))
			.andExpect(jsonPath("$.itemsInStock").value(3))
			.andExpect(jsonPath("$.byCategory[0].label").value("No category"))
			.andExpect(jsonPath("$.byCategory[0].value").value("1300.00"))
			.andExpect(jsonPath("$.byCategory[1].label").value("Drinks"))
			.andExpect(jsonPath("$.risk.out").value(1))
			.andExpect(jsonPath("$.risk.atRisk").value(1))
			// Rice: 1000 kg against 5 kg a day keeps 450 kg for 90 days; 550 kg × 1.20 is excess.
			.andExpect(jsonPath("$.excess.value").value("660.00"))
			.andExpect(jsonPath("$.slow.items").value(1))
			.andExpect(jsonPath("$.slow.value").value("100.00"))
			.andExpect(jsonPath("$.accuracy.medianWape").value("0.2000"));

		// Water in the North Depot lasts 14 ÷ 4 a day = 3.5 days, less than the 5-day lead time.
		getAs(owner, "/api/v1/analytics/stock-risk")
			.andExpect(jsonPath("$[0].risk").value("OUT"))
			.andExpect(jsonPath("$[0].warehouseCode").value("SOUTH"))
			.andExpect(jsonPath("$[1].risk").value("AT_RISK"))
			.andExpect(jsonPath("$[1].coverDays").value("3.5"))
			.andExpect(jsonPath("$[1].leadTimeDays").value(5))
			.andExpect(jsonPath("$[1].supplierName").value("Riverbend"))
			.andExpect(jsonPath("$[1].coveredByIncoming").value(false));
		getAs(owner, "/api/v1/analytics/excess").andExpect(jsonPath("$[0].excessQuantity").value("550.000"))
			.andExpect(jsonPath("$[0].coverDays").value("200.0"));
		getAs(owner, "/api/v1/analytics/slow-movers").andExpect(jsonPath("$[0].sku").value("SNK-009"))
			.andExpect(jsonPath("$[0].reason").value("NEVER_SOLD"));
		getAs(owner, "/api/v1/analytics/accuracy").andExpect(jsonPath("$.categories.length()").value(2))
			.andExpect(jsonPath("$.leastAccurate[0].wape").value("0.3000"))
			.andExpect(jsonPath("$.methods.SES").value(3));

		// One warehouse at a time.
		getAs(owner, "/api/v1/analytics/overview?warehouse=" + south).andExpect(jsonPath("$.stockValue").value("0.00"))
			.andExpect(jsonPath("$.risk.out").value(1))
			.andExpect(jsonPath("$.risk.atRisk").value(0));
	}

	@Test
	void stockHealthBandsAndTheWeeklySalesTrend() throws Exception {
		getAs(owner, "/api/v1/analytics/overview")
			.andExpect(jsonPath("$.health[*].label").value(contains("OUT", "AT_RISK", "LOW", "HEALTHY", "EXCESS", "NOT_SELLING")))
			.andExpect(jsonPath("$.health[0].items").value(1))
			.andExpect(jsonPath("$.health[1].items").value(1))
			.andExpect(jsonPath("$.health[3].items").value(0))
			.andExpect(jsonPath("$.health[4].value").value("1200.00"))
			// The gum is in stock with no forecast and no sales.
			.andExpect(jsonPath("$.health[5].items").value(1))
			.andExpect(jsonPath("$.health[5].value").value("100.00"));

		// 10 cases of water sold two weeks ago, at a standard cost of 2.
		jdbc.sql("UPDATE product SET unit_cost = 2 WHERE id = :id").param("id", UUID.fromString(water)).update();
		UUID batch = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO import_batch (id, organization_id, type, file_name, file_hash, content, row_count, headers, status,
				    created_by, created_at, committed_at)
				VALUES (:id, :org, 'SALES', 'sales.csv', '\\x00', '', 1, '[]', 'COMMITTED', :user, now(), now())
				""").param("id", batch).param("org", org).param("user", ownerId).update();
		LocalDate twoWeeksAgo = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(2);
		jdbc.sql("""
				INSERT INTO sales_transaction (id, organization_id, import_batch_id, product_id, warehouse_id, sold_on, quantity,
				    dedupe_key, created_at)
				VALUES (:id, :org, :batch, :p, :w, :day, 10, 'k1', now())
				""").param("id", UUID.randomUUID()).param("org", org).param("batch", batch)
			.param("p", UUID.fromString(water)).param("w", UUID.fromString(north)).param("day", twoWeeksAgo.plusDays(2)).update();

		getAs(owner, "/api/v1/analytics/sales-trend")
			.andExpect(jsonPath("$.lastActualWeek").value(twoWeeksAgo.toString()))
			// 52 weeks of history and 13 forecast weeks.
			.andExpect(jsonPath("$.weeks.length()").value(65))
			.andExpect(jsonPath("$.weeks[51].week").value(twoWeeksAgo.toString()))
			.andExpect(jsonPath("$.weeks[51].actual").value("20.00"))
			.andExpect(jsonPath("$.weeks[50].actual").value("0.00"))
			// Water's forecast: 28 + 14 cases a week, at 2 each.
			.andExpect(jsonPath("$.weeks[52].forecast").value("84.00"))
			.andExpect(jsonPath("$.weeks[52].actual").isEmpty());
		getAs(owner, "/api/v1/analytics/sales-trend?warehouse=" + south).andExpect(jsonPath("$.lastActualWeek").isEmpty())
			.andExpect(jsonPath("$.weeks[0].forecast").value("28.00"));
	}

	@Test
	void goodsOnOrderCoverARiskAndShowAsUpcomingReceipts() throws Exception {
		String order = json(postAs(owner, "/api/v1/purchase-orders", """
				{"supplierId": "%s", "warehouseId": "%s", "lines": [{"productId": "%s", "quantity": "100", "unitPrice": "6.10"}],
				 "idempotencyKey": "%s"}
				""".formatted(supplier, north, water, UUID.randomUUID())).andExpect(status().isCreated()).andReturn(), "$.id");
		postAs(owner, "/api/v1/purchase-orders/" + order + "/approve", "{}").andExpect(status().isOk());
		postAs(owner, "/api/v1/purchase-orders/" + order + "/send", "{}").andExpect(status().isOk());

		getAs(owner, "/api/v1/analytics/stock-risk").andExpect(jsonPath("$[1].onOrder").value("100.000"))
			.andExpect(jsonPath("$[1].coveredByIncoming").value(true));
		getAs(owner, "/api/v1/analytics/upcoming-receipts").andExpect(jsonPath("$[0].number").value("PO-00001"))
			.andExpect(jsonPath("$[0].openValue").value("610.00"))
			.andExpect(jsonPath("$[0].late").value(false));
		getAs(owner, "/api/v1/analytics/overview").andExpect(jsonPath("$.risk.coveredByIncoming").value(1))
			.andExpect(jsonPath("$.receipts.nextSevenDays").value(1))
			.andExpect(jsonPath("$.receipts.openValue").value("610.00"));
	}

	@Test
	void exportsAreCsvWithFormulasDisarmedAndAudited() throws Exception {
		var result = getAs(owner, "/api/v1/exports/stock.csv")
			.andExpect(status().isOk())
			.andExpect(header().string("Content-Disposition", containsString("stockpilot-stock-")))
			.andExpect(header().string("Content-Type", containsString("text/csv")))
			.andReturn();
		String csv = new String(result.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
		assertThat(csv).startsWith("﻿SKU,Product,Category");
		assertThat(csv).contains("SNK-009,\"'=HYPERLINK(\"\"x\"\")\"");
		assertThat(csv).contains("PAN-001,Rice,,KG,NORTH,1000,0,1000,1.2,1200,0,0,35,FORECAST,200,OK");
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("analytics.exported"))
			.andExpect(jsonPath("$.items[0].details.kind").value("stock"))
			.andExpect(jsonPath("$.items[0].details.rows").value(4));

		for (String kind : new String[] { "stock-risk", "excess", "slow-movers", "upcoming-receipts", "movements" }) {
			getAs(owner, "/api/v1/exports/" + kind + ".csv?warehouse=" + north).andExpect(status().isOk());
		}
		getAs(owner, "/api/v1/exports/passwords.csv").andExpect(status().isNotFound());

		// Every role can see and export; other organisations can't use our warehouse.
		Cookie analyst = addMember(owner, "An Alyst", "an@example.test", "ANALYST");
		getAs(analyst, "/api/v1/exports/stock-risk.csv").andExpect(status().isOk());
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/analytics/overview?warehouse=" + north).andExpect(status().isNotFound());
		getAs(rival, "/api/v1/exports/stock.csv?warehouse=" + north).andExpect(status().isNotFound());
		getAs(rival, "/api/v1/analytics/overview").andExpect(jsonPath("$.stockValue").value("0.00"))
			.andExpect(jsonPath("$.accuracy").isEmpty());
	}

	UUID forecastRun() {
		LocalDate monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		UUID run = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO forecast_run (id, organization_id, method, horizon_weeks, history_until, status, created_by,
				    created_at, finished_at)
				VALUES (:id, :org, 'AUTO', 13, :until, 'DONE', :user, now(), now())
				""").param("id", run).param("org", org).param("until", monday.minusWeeks(1)).param("user", ownerId).update();
		return run;
	}

	/** A flat weekly forecast for the next 13 weeks. */
	void series(UUID run, String product, String warehouse, int weekly, String wape) {
		LocalDate monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		UUID series = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO forecast_series (id, organization_id, run_id, product_id, warehouse_id, method, history_weeks,
				    zero_weeks, low_confidence, rmse, mae, wape, bias, origins)
				VALUES (:id, :org, :run, :p, :w, 'SES', 100, 0, false, 3, 2, :wape, 0, 8)
				""").param("id", series).param("org", org).param("run", run).param("p", UUID.fromString(product))
			.param("w", UUID.fromString(warehouse)).param("wape", new java.math.BigDecimal(wape)).update();
		for (int k = 0; k < 13; k++) {
			jdbc.sql("""
					INSERT INTO forecast_value (series_id, week_start, quantity, low, high) VALUES (:s, :w, :q, 0, :q)
					""").param("s", series).param("w", monday.plusWeeks(k)).param("q", weekly).update();
		}
	}
}
