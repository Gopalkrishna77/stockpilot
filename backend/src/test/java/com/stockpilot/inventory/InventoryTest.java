package com.stockpilot.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class InventoryTest extends IntegrationTest {

	Cookie owner;
	String water;
	String rice;
	String north;
	String south;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Foods", "Ada Owner", "ada@example.test");
		water = product("BEV-001", "CASE", "6.00");
		rice = product("PAN-001", "KG", "1.20");
		north = warehouse("NORTH", false);
		south = warehouse("SOUTH", false);
	}

	String product(String sku, String unit, String cost) throws Exception {
		return json(postAs(owner, "/api/v1/products", """
				{"sku": "%s", "name": "%s", "unit": "%s", "unitCost": "%s"}
				""".formatted(sku, sku, unit, cost)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String warehouse(String code, boolean negative) throws Exception {
		return json(postAs(owner, "/api/v1/warehouses", """
				{"code": "%s", "name": "%s", "allowNegativeStock": %s}
				""".formatted(code, code, negative)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	static String key() {
		return UUID.randomUUID().toString();
	}

	ResultActions move(Cookie who, String kind, String product, String warehouse, String quantity, String extra)
			throws Exception {
		return postAs(who, "/api/v1/inventory/" + kind, """
				{"productId": "%s", "warehouseId": "%s", "quantity": "%s", "idempotencyKey": "%s"%s}
				""".formatted(product, warehouse, quantity, key(), extra == null ? "" : ", " + extra));
	}

	String receive(String product, String warehouse, String quantity, String cost) throws Exception {
		return json(move(owner, "receipts", product, warehouse, quantity, "\"unitCost\": \"" + cost + "\"")
			.andExpect(status().isCreated()).andReturn(), "$.id");
	}

	BigDecimal onHand(String product, String warehouse) {
		return jdbc.sql("SELECT coalesce(sum(on_hand), 0) FROM inventory_balance WHERE product_id = :p AND warehouse_id = :w")
			.param("p", UUID.fromString(product))
			.param("w", UUID.fromString(warehouse))
			.query(BigDecimal.class)
			.single();
	}

	void ledgerMatches() throws Exception {
		getAs(owner, "/api/v1/inventory/check").andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	void receiptsSetAWeightedAverageCostAndTheLedgerKeepsARunningBalance() throws Exception {
		receive(water, north, "10", "6.00");
		receive(water, north, "30", "7.00");
		// (10 × 6 + 30 × 7) ÷ 40 = 6.75
		getAs(owner, "/api/v1/inventory/products/" + water).andExpect(status().isOk())
			.andExpect(jsonPath("$.warehouses[0].code").value("NORTH"))
			.andExpect(jsonPath("$.warehouses[0].onHand").value("40.000"))
			.andExpect(jsonPath("$.warehouses[0].averageCost").value("6.7500"))
			.andExpect(jsonPath("$.warehouses[0].value").value("270.00"))
			.andExpect(jsonPath("$.warehouses[1].onHand").value("0"));

		move(owner, "shipments", water, north, "4", null).andExpect(status().isCreated())
			.andExpect(jsonPath("$.type").value("SHIPMENT"))
			.andExpect(jsonPath("$.quantity").value("-4.000"))
			.andExpect(jsonPath("$.unitCost").value("6.7500"))
			.andExpect(jsonPath("$.onHandAfter").value("36.000"));
		getAs(owner, "/api/v1/inventory/movements?product=" + water).andExpect(jsonPath("$.totalItems").value(3))
			.andExpect(jsonPath("$.items[0].onHandAfter").value("36.000"))
			.andExpect(jsonPath("$.items[2].onHandAfter").value("10.000"));
		getAs(owner, "/api/v1/inventory/balances?warehouse=" + north)
			.andExpect(jsonPath("$.totalItems").value(2))
			.andExpect(jsonPath("$.totals[?(@.code == 'NORTH')].value").value("243.00"));
		ledgerMatches();
	}

	@Test
	void stockNeverGoesBelowZeroAndQuantitiesFollowTheUnit() throws Exception {
		receive(water, north, "5", "6.00");
		move(owner, "shipments", water, north, "6", null).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("not_enough_stock"))
			.andExpect(jsonPath("$.errors[0].message").value("Only 5 case of BEV-001 available in NORTH."));
		move(owner, "shipments", water, north, "5", null).andExpect(status().isCreated());
		assertThat(onHand(water, north)).isEqualByComparingTo("0");

		move(owner, "receipts", water, north, "1.5", null).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("quantity"));
		move(owner, "receipts", rice, north, "12.345", "\"unitCost\": \"1.2\"").andExpect(status().isCreated());
		assertThat(onHand(rice, north)).isEqualByComparingTo("12.345");

		// The database refuses it too, even if the application were bypassed.
		assertThatThrownBy(() -> jdbc.sql("UPDATE inventory_balance SET on_hand = -1 WHERE product_id = :p")
			.param("p", UUID.fromString(rice))
			.update()).hasMessageContaining("not enough stock");
	}

	@Test
	void aWarehouseCanBeAllowedToGoNegative() throws Exception {
		String yard = warehouse("YARD", true);
		move(owner, "shipments", water, yard, "3", null).andExpect(status().isCreated())
			.andExpect(jsonPath("$.onHandAfter").value("-3.000"));
		receive(water, yard, "10", "6.50");
		assertThat(onHand(water, yard)).isEqualByComparingTo("7");
		ledgerMatches();
	}

	@Test
	void twentyPeopleShippingTheLastTenUnitsAtOnceNeverOversell() throws Exception {
		receive(water, north, "10", "6.00");
		ExecutorService pool = Executors.newFixedThreadPool(8);
		List<Future<Integer>> results = new ArrayList<>();
		try {
			for (int i = 0; i < 20; i++) {
				results.add(pool.submit(() -> move(owner, "shipments", water, north, "1", null).andReturn()
					.getResponse()
					.getStatus()));
			}
			int shipped = 0;
			int refused = 0;
			for (Future<Integer> f : results) {
				int code = f.get();
				if (code == 201) {
					shipped++;
				}
				else if (code == 409) {
					refused++;
				}
			}
			assertThat(shipped).isEqualTo(10);
			assertThat(refused).isEqualTo(10);
		}
		finally {
			pool.shutdown();
		}
		assertThat(onHand(water, north)).isEqualByComparingTo("0");
		assertThat(jdbc.sql("SELECT min(on_hand_after) FROM inventory_movement").query(BigDecimal.class).single())
			.isEqualByComparingTo("0");
		ledgerMatches();
	}

	@Test
	void sendingTheSameRequestTwiceRecordsItOnce() throws Exception {
		String body = """
				{"productId": "%s", "warehouseId": "%s", "quantity": "10", "unitCost": "6", "idempotencyKey": "same-key-123"}
				""".formatted(water, north);
		String first = json(postAs(owner, "/api/v1/inventory/receipts", body).andExpect(status().isCreated()).andReturn(), "$.id");
		String second = json(postAs(owner, "/api/v1/inventory/receipts", body).andExpect(status().isCreated()).andReturn(), "$.id");
		assertThat(second).isEqualTo(first);
		assertThat(onHand(water, north)).isEqualByComparingTo("10");
	}

	@Test
	void reservationsHoldStockBackUntilShippedOrCancelled() throws Exception {
		receive(water, north, "10", "6.00");
		String order = json(postAs(owner, "/api/v1/inventory/reservations", """
				{"productId": "%s", "warehouseId": "%s", "quantity": "6", "reference": "SO-1001", "idempotencyKey": "%s"}
				""".formatted(water, north, key())).andExpect(status().isCreated()).andReturn(), "$.id");
		getAs(owner, "/api/v1/inventory/products/" + water).andExpect(jsonPath("$.warehouses[0].reserved").value("6.000"))
			.andExpect(jsonPath("$.warehouses[0].available").value("4.000"));

		// Others can't take the reserved stock.
		move(owner, "shipments", water, north, "5", null).andExpect(status().isConflict());
		postAs(owner, "/api/v1/inventory/reservations", """
				{"productId": "%s", "warehouseId": "%s", "quantity": "5", "reference": "SO-1002", "idempotencyKey": "%s"}
				""".formatted(water, north, key())).andExpect(status().isConflict());
		// The order itself can.
		move(owner, "shipments", water, north, "5", "\"reservationId\": \"" + order + "\"").andExpect(status().isCreated());
		move(owner, "shipments", water, north, "2", "\"reservationId\": \"" + order + "\"").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("more_than_reserved"));
		getAs(owner, "/api/v1/inventory/reservations").andExpect(jsonPath("$[0].remaining").value("1.000"));

		postAs(owner, "/api/v1/inventory/reservations/" + order + "/cancel", "{}").andExpect(status().isNoContent());
		getAs(owner, "/api/v1/inventory/products/" + water).andExpect(jsonPath("$.warehouses[0].reserved").value("0.000"))
			.andExpect(jsonPath("$.warehouses[0].available").value("5.000"));
		postAs(owner, "/api/v1/inventory/reservations/" + order + "/cancel", "{}").andExpect(status().isConflict());
		ledgerMatches();
	}

	@Test
	void countsAdjustStockToWhatIsThereAndNeedTheRightRole() throws Exception {
		receive(water, north, "10", "6.00");
		postAs(owner, "/api/v1/inventory/adjustments", """
				{"productId": "%s", "warehouseId": "%s", "countedQuantity": "7", "reason": "COUNT", "idempotencyKey": "%s"}
				""".formatted(water, north, key())).andExpect(status().isCreated())
			.andExpect(jsonPath("$.quantity").value("-3.000"))
			.andExpect(jsonPath("$.reason").value("COUNT"));
		postAs(owner, "/api/v1/inventory/adjustments", """
				{"productId": "%s", "warehouseId": "%s", "countedQuantity": "7", "reason": "COUNT", "idempotencyKey": "%s"}
				""".formatted(water, north, key())).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("nothing_to_adjust"));
		postAs(owner, "/api/v1/inventory/adjustments", """
				{"productId": "%s", "warehouseId": "%s", "change": "-2", "reason": "DAMAGED", "idempotencyKey": "%s"}
				""".formatted(water, north, key())).andExpect(status().isCreated());
		assertThat(onHand(water, north)).isEqualByComparingTo("5");
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("stock.adjusted"))
			.andExpect(jsonPath("$.items[0].details.reason").value("DAMAGED"));

		Cookie operator = addMember(owner, "Op Erator", "op@example.test", "WAREHOUSE_OPERATOR");
		postAs(operator, "/api/v1/inventory/adjustments", """
				{"productId": "%s", "warehouseId": "%s", "change": "1", "reason": "FOUND", "idempotencyKey": "%s"}
				""".formatted(water, north, key())).andExpect(status().isForbidden());
		move(operator, "shipments", water, north, "1", null).andExpect(status().isCreated());
		Cookie analyst = addMember(owner, "An Alyst", "an@example.test", "ANALYST");
		move(analyst, "receipts", water, north, "1", null).andExpect(status().isForbidden());
		getAs(analyst, "/api/v1/inventory/balances").andExpect(status().isOk());
	}

	@Test
	void mistakesAreReversedOnceAndNeverEdited() throws Exception {
		String receipt = receive(water, north, "10", "6.00");
		receive(water, north, "10", "8.00");
		postAs(owner, "/api/v1/inventory/movements/" + receipt + "/reverse", "{\"note\": \"Wrong product\"}")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.type").value("REVERSAL"))
			.andExpect(jsonPath("$.quantity").value("-10.000"))
			.andExpect(jsonPath("$.reversesId").value(receipt));
		assertThat(onHand(water, north)).isEqualByComparingTo("10");
		// Taking the 6.00 goods back out leaves the 8.00 ones.
		getAs(owner, "/api/v1/inventory/products/" + water).andExpect(jsonPath("$.warehouses[0].averageCost").value("8.0000"));
		postAs(owner, "/api/v1/inventory/movements/" + receipt + "/reverse", "{}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("already_reversed"));

		// A reversal that would take stock below zero is refused like any shipment.
		String small = receive(rice, north, "2", "1.20");
		move(owner, "shipments", rice, north, "2", null).andExpect(status().isCreated());
		postAs(owner, "/api/v1/inventory/movements/" + small + "/reverse", "{}").andExpect(status().isConflict());

		assertThatThrownBy(() -> jdbc.sql("UPDATE inventory_movement SET quantity = 99").update())
			.hasMessageContaining("cannot be changed or deleted");
		assertThatThrownBy(() -> jdbc.sql("DELETE FROM inventory_movement").update())
			.hasMessageContaining("cannot be changed or deleted");
		ledgerMatches();
	}

	@Test
	void transfersShowAsInTransitUntilReceivedAndCanBeCancelled() throws Exception {
		receive(water, north, "20", "6.00");
		String transfer = json(postAs(owner, "/api/v1/inventory/transfers", """
				{"productId": "%s", "fromWarehouseId": "%s", "toWarehouseId": "%s", "quantity": "8", "idempotencyKey": "%s"}
				""".formatted(water, north, south, key())).andExpect(status().isCreated()).andReturn(), "$.id");
		getAs(owner, "/api/v1/inventory/products/" + water).andExpect(jsonPath("$.warehouses[0].onHand").value("12.000"))
			.andExpect(jsonPath("$.warehouses[1].onHand").value("0"))
			.andExpect(jsonPath("$.warehouses[1].inTransit").value("8.000"));
		getAs(owner, "/api/v1/inventory/transfers").andExpect(jsonPath("$[0].status").value("IN_TRANSIT"));

		postAs(owner, "/api/v1/inventory/transfers/" + transfer + "/receive", "{}").andExpect(status().isNoContent());
		assertThat(onHand(water, south)).isEqualByComparingTo("8");
		getAs(owner, "/api/v1/inventory/products/" + water).andExpect(jsonPath("$.warehouses[1].averageCost").value("6.0000"))
			.andExpect(jsonPath("$.warehouses[1].inTransit").value("0"));
		postAs(owner, "/api/v1/inventory/transfers/" + transfer + "/receive", "{}").andExpect(status().isConflict());

		String back = json(postAs(owner, "/api/v1/inventory/transfers", """
				{"productId": "%s", "fromWarehouseId": "%s", "toWarehouseId": "%s", "quantity": "3", "idempotencyKey": "%s"}
				""".formatted(water, south, north, key())).andExpect(status().isCreated()).andReturn(), "$.id");
		postAs(owner, "/api/v1/inventory/transfers/" + back + "/cancel", "{}").andExpect(status().isNoContent());
		assertThat(onHand(water, south)).isEqualByComparingTo("8");
		postAs(owner, "/api/v1/inventory/transfers", """
				{"productId": "%s", "fromWarehouseId": "%s", "toWarehouseId": "%s", "quantity": "99", "idempotencyKey": "%s"}
				""".formatted(water, south, north, key())).andExpect(status().isConflict());
		postAs(owner, "/api/v1/inventory/transfers", """
				{"productId": "%s", "fromWarehouseId": "%s", "toWarehouseId": "%s", "quantity": "1", "idempotencyKey": "%s"}
				""".formatted(water, south, south, key())).andExpect(status().isBadRequest());

		String out = jdbc.sql("SELECT id::text FROM inventory_movement WHERE type = 'TRANSFER_OUT' LIMIT 1")
			.query(String.class)
			.single();
		postAs(owner, "/api/v1/inventory/movements/" + out + "/reverse", "{}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("not_reversible"));
		ledgerMatches();
	}

	@Test
	void archivedProductsCantMoveAndBinsMustBelongToTheWarehouse() throws Exception {
		String bin = json(postAs(owner, "/api/v1/warehouses/" + south + "/locations", "{\"code\": \"A-01\"}")
			.andReturn(), "$.locations[0].id");
		move(owner, "receipts", water, north, "1", "\"locationId\": \"" + bin + "\"").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("locationId"));
		move(owner, "receipts", water, south, "1", "\"locationId\": \"" + bin + "\"").andExpect(status().isCreated())
			.andExpect(jsonPath("$.locationCode").value("A-01"));

		postAs(owner, "/api/v1/products/" + water + "/archive", "{}");
		move(owner, "receipts", water, north, "1", null).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("product_archived"));
	}

	@Test
	void theLedgerCheckSpotsABalanceThatDisagrees() throws Exception {
		receive(water, north, "10", "6.00");
		ledgerMatches();
		jdbc.sql("UPDATE inventory_balance SET on_hand = 11").update();
		getAs(owner, "/api/v1/inventory/check").andExpect(jsonPath("$.length()").value(1))
			.andExpect(jsonPath("$[0].sku").value("BEV-001"))
			.andExpect(jsonPath("$[0].balance").value("11.000"))
			.andExpect(jsonPath("$[0].ledger").value("10.000"));
	}

	@Test
	void otherOrganisationsSeeAndTouchNothing() throws Exception {
		String receipt = receive(water, north, "10", "6.00");
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/inventory/products/" + water).andExpect(status().isNotFound());
		getAs(rival, "/api/v1/inventory/movements").andExpect(jsonPath("$.totalItems").value(0));
		getAs(rival, "/api/v1/inventory/balances").andExpect(jsonPath("$.totalItems").value(0));
		postAs(rival, "/api/v1/inventory/movements/" + receipt + "/reverse", "{}").andExpect(status().isNotFound());
		move(rival, "shipments", water, north, "1", null).andExpect(status().isBadRequest());
	}
}
