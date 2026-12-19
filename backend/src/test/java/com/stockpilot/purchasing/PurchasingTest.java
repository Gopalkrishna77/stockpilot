package com.stockpilot.purchasing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class PurchasingTest extends IntegrationTest {

	Cookie owner;
	Cookie buyer;
	Cookie manager;
	Cookie operator;
	UUID org;
	UUID ownerId;
	String water;
	String rice;
	String north;
	String supplier;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Foods", "Ada Owner", "ada@example.test");
		org = UUID.fromString(json(getAs(owner, "/api/v1/auth/me").andReturn(), "$.organization.id"));
		ownerId = UUID.fromString(json(getAs(owner, "/api/v1/auth/me").andReturn(), "$.user.id"));
		buyer = addMember(owner, "Bo Buyer", "bo@example.test", "PURCHASING");
		manager = addMember(owner, "Mo Manager", "mo@example.test", "INVENTORY_MANAGER");
		operator = addMember(owner, "Op Erator", "op@example.test", "WAREHOUSE_OPERATOR");
		water = json(postAs(owner, "/api/v1/products", "{\"sku\": \"BEV-001\", \"name\": \"Water\", \"unit\": \"CASE\"}").andReturn(), "$.id");
		rice = json(postAs(owner, "/api/v1/products", "{\"sku\": \"PAN-001\", \"name\": \"Rice\", \"unit\": \"KG\"}").andReturn(), "$.id");
		north = json(postAs(owner, "/api/v1/warehouses", "{\"code\": \"NORTH\", \"name\": \"North\"}").andReturn(), "$.id");
		supplier = json(postAs(owner, "/api/v1/suppliers", "{\"name\": \"Riverbend\", \"defaultLeadTimeDays\": 5}").andReturn(), "$.id");
		putAs(owner, "/api/v1/suppliers/%s/products/%s".formatted(supplier, water), """
				{"minOrderQty": "10", "orderMultiple": "5", "unitPrice": "6.10", "preferred": true}
				""").andExpect(status().isOk());
	}

	String order(Cookie who, String lines) throws Exception {
		return json(postAs(who, "/api/v1/purchase-orders", """
				{"supplierId": "%s", "warehouseId": "%s", "lines": [%s], "idempotencyKey": "%s"}
				""".formatted(supplier, north, lines, UUID.randomUUID())).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String line(String product, String quantity, String price) {
		return "{\"productId\": \"%s\", \"quantity\": \"%s\", \"unitPrice\": \"%s\"}".formatted(product, quantity, price);
	}

	String receipt(String... lineAndQuantity) {
		StringBuilder lines = new StringBuilder();
		for (int i = 0; i < lineAndQuantity.length; i += 2) {
			lines.append(i == 0 ? "" : ", ")
				.append("{\"lineId\": \"%s\", \"quantity\": \"%s\"}".formatted(lineAndQuantity[i], lineAndQuantity[i + 1]));
		}
		return "{\"lines\": [%s], \"deliveryNote\": \"DN-1\", \"idempotencyKey\": \"%s\"}".formatted(lines, UUID.randomUUID());
	}

	BigDecimal[] balance(String product) {
		return jdbc.sql("SELECT on_hand, average_cost FROM inventory_balance WHERE product_id = :p AND warehouse_id = :w")
			.param("p", UUID.fromString(product))
			.param("w", UUID.fromString(north))
			.query((rs, n) -> new BigDecimal[] { rs.getBigDecimal(1), rs.getBigDecimal(2) })
			.single();
	}

	@Test
	void anOrderIsApprovedBySomeoneElseSentAndReceivedInParts() throws Exception {
		// 10 cases already in stock at 6.00.
		postAs(owner, "/api/v1/inventory/receipts", """
				{"productId": "%s", "warehouseId": "%s", "quantity": "10", "unitCost": "6", "idempotencyKey": "%s"}
				""".formatted(water, north, UUID.randomUUID())).andExpect(status().isCreated());
		String id = order(buyer, line(water, "100", "8") + ", " + line(rice, "50.5", "1.20"));
		getAs(buyer, "/api/v1/purchase-orders/" + id).andExpect(jsonPath("$.number").value("PO-00001"))
			.andExpect(jsonPath("$.status").value("DRAFT"))
			.andExpect(jsonPath("$.leadTimeDays").value(5))
			// 800 + 60.60
			.andExpect(jsonPath("$.total").value("860.60"))
			.andExpect(jsonPath("$.canApprove").value(false))
			.andExpect(jsonPath("$.approvalNote").value(containsString("Waiting for approval")));

		// The buyer can't approve, and an approver can't approve an order they drafted themselves.
		postAs(buyer, "/api/v1/purchase-orders/" + id + "/approve", "{}").andExpect(status().isForbidden());
		UUID managerId = jdbc.sql("SELECT id FROM app_user WHERE email = 'mo@example.test'").query(UUID.class).single();
		UUID buyerId = jdbc.sql("SELECT id FROM app_user WHERE email = 'bo@example.test'").query(UUID.class).single();
		jdbc.sql("UPDATE purchase_order SET created_by = :m WHERE id = :id").param("m", managerId).param("id", UUID.fromString(id)).update();
		postAs(manager, "/api/v1/purchase-orders/" + id + "/approve", "{}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("separation_of_duties"));
		jdbc.sql("UPDATE purchase_order SET created_by = :b WHERE id = :id").param("b", buyerId).param("id", UUID.fromString(id)).update();

		postAs(manager, "/api/v1/purchase-orders/" + id + "/approve", "{}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("APPROVED"))
			.andExpect(jsonPath("$.approved.name").value("Mo Manager"));
		String waterLine = json(getAs(buyer, "/api/v1/purchase-orders/" + id).andReturn(), "$.lines[0].id");
		String riceLine = json(getAs(buyer, "/api/v1/purchase-orders/" + id).andReturn(), "$.lines[1].id");
		postAs(operator, "/api/v1/purchase-orders/" + id + "/receipts", receipt(waterLine, "10"))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("not_receivable"));

		postAs(buyer, "/api/v1/purchase-orders/" + id + "/send", "{\"sentVia\": \"Email\"}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("SENT"))
			.andExpect(jsonPath("$.expectedOn").value(LocalDate.now(ZoneOffset.UTC).plusDays(5).toString()));

		// Part of the water arrives. It moves the average cost: (10 × 6 + 30 × 8) ÷ 40 = 7.50.
		String first = receipt(waterLine, "30", riceLine, "0");
		postAs(operator, "/api/v1/purchase-orders/" + id + "/receipts", first).andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("PARTLY_RECEIVED"))
			.andExpect(jsonPath("$.lines[0].open").value("70.000"))
			.andExpect(jsonPath("$.actualLeadTimeDays").value(0))
			.andExpect(jsonPath("$.receipts[0].receivedBy").value("Op Erator"));
		// Sending the same delivery twice records it once.
		postAs(operator, "/api/v1/purchase-orders/" + id + "/receipts", first).andExpect(status().isCreated());
		BigDecimal[] after = balance(water);
		assertThat(after[0]).isEqualByComparingTo("40");
		assertThat(after[1]).isEqualByComparingTo("7.5");
		getAs(owner, "/api/v1/inventory/movements?product=" + water)
			.andExpect(jsonPath("$.items[0].reference").value("PO-00001 · DN-1"));

		// Up to 10% over is fine; beyond that needs a new order.
		postAs(operator, "/api/v1/purchase-orders/" + id + "/receipts", receipt(waterLine, "81"))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.errors[0].field").value("lines[0].quantity"));
		postAs(operator, "/api/v1/purchase-orders/" + id + "/receipts", receipt(waterLine, "80", riceLine, "50.5"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("RECEIVED"))
			.andExpect(jsonPath("$.lines[0].received").value("110.000"))
			.andExpect(jsonPath("$.receipts.length()").value(2));
		assertThat(balance(water)[0]).isEqualByComparingTo("120");
		postAs(operator, "/api/v1/purchase-orders/" + id + "/receipts", receipt(waterLine, "1"))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("not_receivable"));

		// Receipts against an order are corrected with an adjustment, not reversed.
		String movement = json(getAs(owner, "/api/v1/purchase-orders/" + id).andReturn(), "$.receipts[0].lines[0].movementId");
		postAs(owner, "/api/v1/inventory/movements/" + movement + "/reverse", "{}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("from_purchase_order"));

		getAs(owner, "/api/v1/purchase-orders/lead-times").andExpect(jsonPath("$[0].supplierName").value("Riverbend"))
			.andExpect(jsonPath("$[0].expectedDays").value(5))
			.andExpect(jsonPath("$[0].orders").value(1))
			.andExpect(jsonPath("$[0].onTime").value(1));
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("purchase_order.received"))
			.andExpect(jsonPath("$.items[0].details.complete").value(true));
	}

	@Test
	void draftsAreEditedAndOrdersCancelledOrClosedWithAReason() throws Exception {
		postAs(buyer, "/api/v1/purchase-orders", """
				{"supplierId": "%s", "warehouseId": "%s", "lines": [%s, %s], "idempotencyKey": "%s"}
				""".formatted(supplier, north, line(water, "10", "6"), line(water, "5", "6"), UUID.randomUUID()))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("duplicate_product"));
		postAs(buyer, "/api/v1/purchase-orders", """
				{"supplierId": "%s", "warehouseId": "%s", "lines": [%s], "idempotencyKey": "%s"}
				""".formatted(supplier, north, line(water, "10.5", "6"), UUID.randomUUID()))
			.andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("lines[0].quantity"));

		String id = order(owner, line(water, "10", "6"));
		putAs(owner, "/api/v1/purchase-orders/" + id, """
				{"supplierId": "%s", "warehouseId": "%s", "note": "Add rice", "lines": [%s, %s]}
				""".formatted(supplier, north, line(water, "20", "6"), line(rice, "25", "1.2")))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.lines.length()").value(2))
			.andExpect(jsonPath("$.total").value("150.00"));
		// The owner may approve their own order; it is recorded.
		postAs(owner, "/api/v1/purchase-orders/" + id + "/approve", "{}").andExpect(status().isOk());
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].details.ownOrder").value(true));
		putAs(owner, "/api/v1/purchase-orders/" + id, """
				{"supplierId": "%s", "warehouseId": "%s", "lines": [%s]}
				""".formatted(supplier, north, line(water, "5", "6"))).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("not_draft"));
		postAs(owner, "/api/v1/purchase-orders/" + id + "/reopen", "{}").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.approved").isEmpty());
		postAs(owner, "/api/v1/purchase-orders/" + id + "/cancel", "{\"reason\": \" \"}").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("reason"));
		postAs(owner, "/api/v1/purchase-orders/" + id + "/cancel", "{\"reason\": \"Supplier out of stock\"}")
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
			.andExpect(jsonPath("$.closeReason").value("Supplier out of stock"));

		// Once goods have arrived, the rest is closed rather than cancelled.
		String second = order(buyer, line(water, "20", "6"));
		postAs(owner, "/api/v1/purchase-orders/" + second + "/approve", "{}").andExpect(status().isOk());
		postAs(buyer, "/api/v1/purchase-orders/" + second + "/send", "{}").andExpect(status().isOk());
		String lineId = json(getAs(buyer, "/api/v1/purchase-orders/" + second).andReturn(), "$.lines[0].id");
		postAs(buyer, "/api/v1/purchase-orders/" + second + "/receipts", receipt(lineId, "12")).andExpect(status().isCreated());
		postAs(buyer, "/api/v1/purchase-orders/" + second + "/cancel", "{\"reason\": \"No longer needed\"}")
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("cannot_cancel"));
		postAs(buyer, "/api/v1/purchase-orders/" + second + "/close", "{\"reason\": \"The rest is discontinued\"}")
			.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"))
			.andExpect(jsonPath("$.closed.name").value("Bo Buyer"));
		// Numbers are never reused.
		getAs(owner, "/api/v1/purchase-orders/" + second).andExpect(jsonPath("$.number").value("PO-00002"));
		getAs(owner, "/api/v1/purchase-orders?status=DONE").andExpect(jsonPath("$.totalItems").value(2));
	}

	@Test
	void acceptedSuggestionsBecomeDraftOrdersAndCountAsOnOrder() throws Exception {
		postAs(owner, "/api/v1/inventory/receipts", """
				{"productId": "%s", "warehouseId": "%s", "quantity": "7", "unitCost": "6", "idempotencyKey": "%s"}
				""".formatted(water, north, UUID.randomUUID())).andExpect(status().isCreated());
		forecast(water, north, 28, 7);
		String run = json(postAs(owner, "/api/v1/replenishment/runs", "{}").andExpect(status().isCreated()).andReturn(), "$.id");
		String suggestion = json(getAs(owner, "/api/v1/replenishment/runs/" + run + "/recommendations").andReturn(), "$.items[0].id");
		postAs(buyer, "/api/v1/purchase-orders/from-recommendations", "{\"runId\": \"%s\"}".formatted(run))
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("nothing_to_order"));
		postAs(buyer, "/api/v1/replenishment/recommendations/" + suggestion + "/decision", "{\"decision\": \"ACCEPTED\"}")
			.andExpect(status().isOk());
		getAs(buyer, "/api/v1/replenishment/runs/latest").andExpect(jsonPath("$.readyToOrder").value(1))
			.andExpect(jsonPath("$.canOrder").value(true));

		String created = postAs(buyer, "/api/v1/purchase-orders/from-recommendations", "{\"runId\": \"%s\"}".formatted(run))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.orders.length()").value(1))
			.andExpect(jsonPath("$.orders[0].supplierName").value("Riverbend"))
			// 85 cases at the supplier's 6.10
			.andExpect(jsonPath("$.orders[0].total").value("518.50"))
			.andReturn()
			.getResponse()
			.getContentAsString();
		String id = com.jayway.jsonpath.JsonPath.read(created, "$.orders[0].id");
		getAs(buyer, "/api/v1/purchase-orders/" + id).andExpect(jsonPath("$.lines[0].recommendationId").value(suggestion));
		// Twice creates nothing new, and the suggestion can no longer be changed.
		postAs(buyer, "/api/v1/purchase-orders/from-recommendations", "{\"runId\": \"%s\"}".formatted(run))
			.andExpect(status().isConflict());
		postAs(buyer, "/api/v1/replenishment/recommendations/" + suggestion + "/decision", "{\"decision\": \"DISMISSED\"}")
			.andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("on_order"));
		getAs(buyer, "/api/v1/replenishment/recommendations/" + suggestion)
			.andExpect(jsonPath("$.purchaseOrderNumber").value("PO-00001"))
			.andExpect(jsonPath("$.canDecide").value(false));

		// The next calculation counts the draft as on order: 7 + 85 is above the reorder point.
		String next = json(postAs(owner, "/api/v1/replenishment/runs", "{}").andExpect(status().isCreated()).andReturn(), "$.id");
		String fresh = json(getAs(owner, "/api/v1/replenishment/runs/" + next + "/recommendations?status=ALL").andReturn(), "$.items[0].id");
		getAs(owner, "/api/v1/replenishment/recommendations/" + fresh).andExpect(jsonPath("$.onOrder").value("85.000"))
			.andExpect(jsonPath("$.position").value("92.000"))
			.andExpect(jsonPath("$.status").value("ENOUGH"));
	}

	@Test
	void rolesListsAndOrganisationsStayApart() throws Exception {
		Cookie analyst = addMember(owner, "An Alyst", "an@example.test", "ANALYST");
		postAs(analyst, "/api/v1/purchase-orders", """
				{"supplierId": "%s", "warehouseId": "%s", "lines": [%s], "idempotencyKey": "%s"}
				""".formatted(supplier, north, line(water, "10", "6"), UUID.randomUUID())).andExpect(status().isForbidden());
		String id = order(buyer, line(water, "10", "6"));
		postAs(operator, "/api/v1/purchase-orders/" + id + "/approve", "{}").andExpect(status().isForbidden());
		postAs(manager, "/api/v1/purchase-orders/" + id + "/approve", "{}").andExpect(status().isOk());
		postAs(buyer, "/api/v1/purchase-orders/" + id + "/send", "{}").andExpect(status().isOk());
		getAs(analyst, "/api/v1/purchase-orders/" + id).andExpect(jsonPath("$.canReceive").value(false))
			.andExpect(jsonPath("$.late").value(false));

		// Past its expected date with nothing received: late.
		jdbc.sql("UPDATE purchase_order SET expected_on = current_date - 2 WHERE id = :id").param("id", UUID.fromString(id)).update();
		getAs(owner, "/api/v1/purchase-orders?status=LATE").andExpect(jsonPath("$.totalItems").value(1))
			.andExpect(jsonPath("$.items[0].late").value(true));
		getAs(owner, "/api/v1/purchase-orders/summary").andExpect(jsonPath("$.late").value(1))
			.andExpect(jsonPath("$.awaiting").value(1))
			.andExpect(jsonPath("$.openValue").value("60.00"));
		getAs(owner, "/api/v1/purchase-orders?status=OPEN&q=riverb").andExpect(jsonPath("$.totalItems").value(1));

		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/purchase-orders/" + id).andExpect(status().isNotFound());
		postAs(rival, "/api/v1/purchase-orders/" + id + "/cancel", "{\"reason\": \"x\"}").andExpect(status().isNotFound());
		getAs(rival, "/api/v1/purchase-orders").andExpect(jsonPath("$.totalItems").value(0));
		// A rival's order can't use our supplier.
		postAs(rival, "/api/v1/purchase-orders", """
				{"supplierId": "%s", "warehouseId": "%s", "lines": [%s], "idempotencyKey": "%s"}
				""".formatted(supplier, north, line(water, "10", "6"), UUID.randomUUID())).andExpect(status().isBadRequest());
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
				""").param("id", run).param("org", org).param("until", monday.minusWeeks(1)).param("user", ownerId).update();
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
}
