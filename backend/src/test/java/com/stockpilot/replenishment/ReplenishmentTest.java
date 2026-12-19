package com.stockpilot.replenishment;

import static org.hamcrest.Matchers.containsString;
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

class ReplenishmentTest extends IntegrationTest {

	Cookie owner;
	UUID org;
	UUID user;
	String water;
	String rice;
	String north;
	String south;
	String supplier;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Foods", "Ada Owner", "ada@example.test");
		org = UUID.fromString(json(getAs(owner, "/api/v1/auth/me").andReturn(), "$.organization.id"));
		user = UUID.fromString(json(getAs(owner, "/api/v1/auth/me").andReturn(), "$.user.id"));
		water = json(postAs(owner, "/api/v1/products", "{\"sku\": \"BEV-001\", \"name\": \"Water\", \"unit\": \"CASE\"}").andReturn(), "$.id");
		rice = json(postAs(owner, "/api/v1/products", "{\"sku\": \"PAN-001\", \"name\": \"Rice\", \"unit\": \"KG\"}").andReturn(), "$.id");
		north = json(postAs(owner, "/api/v1/warehouses", "{\"code\": \"NORTH\", \"name\": \"North\"}").andReturn(), "$.id");
		south = json(postAs(owner, "/api/v1/warehouses", "{\"code\": \"SOUTH\", \"name\": \"South\"}").andReturn(), "$.id");
		supplier = json(postAs(owner, "/api/v1/suppliers", "{\"name\": \"Riverbend\", \"defaultLeadTimeDays\": 5}").andReturn(), "$.id");
		putAs(owner, "/api/v1/suppliers/%s/products/%s".formatted(supplier, water), """
				{"minOrderQty": "10", "orderMultiple": "5", "unitPrice": "6.10", "preferred": true}
				""").andExpect(status().isOk());
		move("receipts", water, north, "19", "\"unitCost\": \"6\"");
		move("receipts", water, south, "3", "\"unitCost\": \"6\"");
		move("receipts", rice, north, "100", "\"unitCost\": \"1.2\"");
		postAs(owner, "/api/v1/inventory/reservations", """
				{"productId": "%s", "warehouseId": "%s", "quantity": "12", "reference": "SO-1", "idempotencyKey": "%s"}
				""".formatted(water, north, UUID.randomUUID())).andExpect(status().isCreated());
		forecast(water, north, 28, 7);
	}

	void move(String kind, String product, String warehouse, String qty, String extra) throws Exception {
		postAs(owner, "/api/v1/inventory/" + kind, """
				{"productId": "%s", "warehouseId": "%s", "quantity": "%s", "idempotencyKey": "%s", %s}
				""".formatted(product, warehouse, qty, UUID.randomUUID(), extra)).andExpect(status().isCreated());
	}

	/** A finished forecast run with a flat weekly forecast and a known past error. */
	void forecast(String product, String warehouse, int weekly, int rmse) {
		LocalDate monday = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
		UUID run = UUID.randomUUID();
		UUID series = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO forecast_run (id, organization_id, method, horizon_weeks, history_until, status, created_by,
				    created_at, finished_at)
				VALUES (:id, :org, 'AUTO', 13, :until, 'DONE', :user, now(), now())
				""").param("id", run).param("org", org).param("until", monday.minusWeeks(1)).param("user", user).update();
		jdbc.sql("""
				INSERT INTO forecast_series (id, organization_id, run_id, product_id, warehouse_id, method, history_weeks,
				    zero_weeks, low_confidence, rmse, mae, wape, bias, origins)
				VALUES (:id, :org, :run, :p, :w, 'SES', 100, 0, false, :rmse, 5, 0.1, 0, 8)
				""").param("id", series).param("org", org).param("run", run).param("p", UUID.fromString(product))
			.param("w", UUID.fromString(warehouse)).param("rmse", rmse).update();
		for (int k = 0; k < 13; k++) {
			jdbc.sql("""
					INSERT INTO forecast_value (series_id, week_start, quantity, low, high) VALUES (:s, :w, :q, 0, :q)
					""").param("s", series).param("w", monday.plusWeeks(k)).param("q", weekly).update();
		}
	}

	String calculate() throws Exception {
		return json(postAs(owner, "/api/v1/replenishment/runs", "{}").andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String recommendation(String run, String sku, String warehouseCode) throws Exception {
		var result = getAs(owner, "/api/v1/replenishment/runs/" + run + "/recommendations?status=ALL&q=" + sku + "&size=100")
			.andReturn();
		String body = result.getResponse().getContentAsString();
		return com.jayway.jsonpath.JsonPath.<java.util.List<String>>read(body,
				"$.items[?(@.warehouseCode == '" + warehouseCode + "')].id").getFirst();
	}

	@Test
	void theSuggestionShowsEveryStepAndMatchesTheSumByHand() throws Exception {
		String run = calculate();
		getAs(owner, "/api/v1/replenishment/runs/latest").andExpect(jsonPath("$.id").value(run))
			.andExpect(jsonPath("$.statuses.ORDER").value(1))
			.andExpect(jsonPath("$.suppliers[0].supplierName").value("Riverbend"))
			// 85 cases at 6.10
			.andExpect(jsonPath("$.suppliers[0].value").value("518.50"));
		String id = recommendation(run, "BEV-001", "NORTH");
		getAs(owner, "/api/v1/replenishment/recommendations/" + id).andExpect(jsonPath("$.status").value("ORDER"))
			.andExpect(jsonPath("$.coverDays").value(12))
			.andExpect(jsonPath("$.leadTimeDemand").value("48.000"))
			.andExpect(jsonPath("$.safetyStock").value("15.075"))
			.andExpect(jsonPath("$.position").value("7.000"))
			.andExpect(jsonPath("$.suggestedQuantity").value("85.000"))
			.andExpect(jsonPath("$.steps[0].detail").value(containsString("lead time 5 days (Riverbend, their usual)")))
			.andExpect(jsonPath("$.forecastSeriesId").isNotEmpty());

		// Rice has stock but no preferred supplier; the South Depot's water has no forecast.
		getAs(owner, "/api/v1/replenishment/recommendations/" + recommendation(run, "PAN-001", "NORTH"))
			.andExpect(jsonPath("$.status").value("NO_SUPPLIER"));
		getAs(owner, "/api/v1/replenishment/recommendations/" + recommendation(run, "BEV-001", "SOUTH"))
			.andExpect(jsonPath("$.status").value("NO_FORECAST"));
	}

	@Test
	void goodsInTransitRulesAndDefaultsChangeTheAnswer() throws Exception {
		// 40 on the way to the North Depot lift the position above the reorder point.
		move("receipts", water, south, "40", "\"unitCost\": \"6\"");
		postAs(owner, "/api/v1/inventory/transfers", """
				{"productId": "%s", "fromWarehouseId": "%s", "toWarehouseId": "%s", "quantity": "40", "idempotencyKey": "%s"}
				""".formatted(water, south, north, UUID.randomUUID())).andExpect(status().isCreated());
		getAs(owner, "/api/v1/replenishment/recommendations/" + recommendation(calculate(), "BEV-001", "NORTH"))
			.andExpect(jsonPath("$.inTransit").value("40.000"))
			.andExpect(jsonPath("$.position").value("47.000"))
			.andExpect(jsonPath("$.status").value("ORDER"));

		// A 99% service level needs more safety stock than 95%.
		putAs(owner, "/api/v1/replenishment/settings", "{\"serviceLevel\": \"0.99\", \"reviewPeriodDays\": 7}")
			.andExpect(status().isOk());
		getAs(owner, "/api/v1/replenishment/recommendations/" + recommendation(calculate(), "BEV-001", "NORTH"))
			.andExpect(jsonPath("$.z").value("2.3263"))
			.andExpect(jsonPath("$.safetyStock").value("21.321"));

		// A manual minimum and maximum stand in where there is no forecast; excluded items are left alone.
		putAs(owner, "/api/v1/replenishment/policies/%s/%s".formatted(water, south),
				"{\"minQuantity\": \"10\", \"maxQuantity\": \"40\"}").andExpect(status().isNoContent());
		putAs(owner, "/api/v1/replenishment/policies/%s/%s".formatted(rice, north), "{\"excluded\": true}")
			.andExpect(status().isNoContent());
		String run = calculate();
		getAs(owner, "/api/v1/replenishment/recommendations/" + recommendation(run, "BEV-001", "SOUTH"))
			.andExpect(jsonPath("$.method").value("MIN_MAX"))
			.andExpect(jsonPath("$.status").value("ORDER"))
			// 40 − 3 = 37, raised to a multiple of 5.
			.andExpect(jsonPath("$.suggestedQuantity").value("40.000"));
		getAs(owner, "/api/v1/replenishment/recommendations/" + recommendation(run, "PAN-001", "NORTH"))
			.andExpect(jsonPath("$.status").value("EXCLUDED"));
		getAs(owner, "/api/v1/replenishment/policies/" + water).andExpect(jsonPath("$[1].custom").value(true))
			.andExpect(jsonPath("$[1].minQuantity").value("10.000"));
		putAs(owner, "/api/v1/replenishment/policies/%s/%s".formatted(water, south),
				"{\"minQuantity\": \"10\"}").andExpect(status().isBadRequest());
	}

	@Test
	void decisionsAreRecordedAndChangesNeedAReason() throws Exception {
		String run = calculate();
		String id = recommendation(run, "BEV-001", "NORTH");
		postAs(owner, "/api/v1/replenishment/recommendations/" + id + "/decision", "{\"decision\": \"OVERRIDDEN\", \"quantity\": \"60\"}")
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("reason"));
		postAs(owner, "/api/v1/replenishment/recommendations/" + id + "/decision",
				"{\"decision\": \"OVERRIDDEN\", \"quantity\": \"60.5\", \"reason\": \"Promotion ending\"}")
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("quantity"));
		postAs(owner, "/api/v1/replenishment/recommendations/" + id + "/decision",
				"{\"decision\": \"OVERRIDDEN\", \"quantity\": \"60\", \"reason\": \"Promotion ending next week\"}")
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.decision").value("OVERRIDDEN"))
			.andExpect(jsonPath("$.suggestedQuantity").value("85.000"))
			.andExpect(jsonPath("$.finalQuantity").value("60.000"))
			.andExpect(jsonPath("$.decidedBy").value("Ada Owner"));
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("replenishment.decided"))
			.andExpect(jsonPath("$.items[0].details.reason").value("Promotion ending next week"))
			.andExpect(jsonPath("$.items[0].details.suggested").value("85"));
		getAs(owner, "/api/v1/replenishment/runs/latest").andExpect(jsonPath("$.suppliers[0].value").value("366.00"));

		// Once recalculated, older suggestions can't be changed.
		calculate();
		postAs(owner, "/api/v1/replenishment/recommendations/" + id + "/decision", "{\"decision\": \"ACCEPTED\"}")
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("superseded"));
	}

	@Test
	void rolesDecideWhoCalculatesAndDecidesAndOrganisationsStayApart() throws Exception {
		Cookie analyst = addMember(owner, "An Alyst", "an@example.test", "ANALYST");
		Cookie buyer = addMember(owner, "Bo Buyer", "bo@example.test", "PURCHASING");
		postAs(analyst, "/api/v1/replenishment/runs", "{}").andExpect(status().isForbidden());
		String run = json(postAs(buyer, "/api/v1/replenishment/runs", "{}").andExpect(status().isCreated()).andReturn(), "$.id");
		String id = recommendation(run, "BEV-001", "NORTH");
		postAs(analyst, "/api/v1/replenishment/recommendations/" + id + "/decision", "{\"decision\": \"ACCEPTED\"}")
			.andExpect(status().isForbidden());
		postAs(buyer, "/api/v1/replenishment/recommendations/" + id + "/decision", "{\"decision\": \"ACCEPTED\"}")
			.andExpect(status().isOk()).andExpect(jsonPath("$.finalQuantity").value("85.000"));
		putAs(buyer, "/api/v1/replenishment/settings", "{\"serviceLevel\": \"0.9\", \"reviewPeriodDays\": 7}")
			.andExpect(status().isForbidden());

		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/replenishment/recommendations/" + id).andExpect(status().isNotFound());
		getAs(rival, "/api/v1/replenishment/runs/latest").andExpect(status().isNoContent());
		putAs(rival, "/api/v1/replenishment/policies/%s/%s".formatted(water, north), "{\"excluded\": true}")
			.andExpect(status().isNotFound());
	}
}
