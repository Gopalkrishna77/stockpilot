package com.stockpilot.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class ImportTest extends IntegrationTest {

	Cookie owner;
	String north;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Foods", "Ada Owner", "ada@example.test");
		north = json(postAs(owner, "/api/v1/warehouses", "{\"code\": \"NORTH\", \"name\": \"North Depot\"}").andReturn(),
				"$.id");
		postAs(owner, "/api/v1/warehouses", "{\"code\": \"SOUTH\", \"name\": \"South Depot\"}");
	}

	ResultActions upload(Cookie who, String type, String name, String csv) throws Exception {
		return upload(who, type, name, csv.getBytes(StandardCharsets.UTF_8));
	}

	ResultActions upload(Cookie who, String type, String name, byte[] bytes) throws Exception {
		return mvc.perform(multipart("/api/v1/imports").file(new MockMultipartFile("file", name, "text/csv", bytes))
			.param("type", type)
			.with(csrf())
			.cookie(who));
	}

	String uploaded(String type, String name, String csv) throws Exception {
		return json(upload(owner, type, name, csv).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	ResultActions validate(String id, String mapping) throws Exception {
		return postAs(owner, "/api/v1/imports/" + id + "/validate", mapping);
	}

	ResultActions commit(String id, boolean skip) throws Exception {
		return postAs(owner, "/api/v1/imports/" + id + "/commit", "{\"skipInvalid\": " + skip + "}");
	}

	void products(String csv) throws Exception {
		String id = uploaded("PRODUCTS", "products.csv", csv);
		validate(id, "{\"mapping\": {\"sku\": \"sku\", \"name\": \"name\", \"unit\": \"unit\"}}").andExpect(status().isOk());
		commit(id, false).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMMITTED"));
	}

	@Test
	void templatesCanBeDownloaded() throws Exception {
		getAs(owner, "/api/v1/imports/templates/sales").andExpect(status().isOk())
			.andExpect(content().string(containsString("date,sku,warehouse,quantity,returned,channel,reference")));
	}

	@Test
	void everyProblemIsListedBeforeAnythingIsSavedAndSkippingIsAChoice() throws Exception {
		products("sku,name,unit\nBEV-001,Water,CASE\n");
		String id = json(upload(owner, "PRODUCTS", "catalogue.csv", """
				Item Code,Product Name,UOM,Category,EAN,Cost
				PAN-001,Rice,kg,Pantry,,1.20
				bev-001,Old water,CASE,,,
				PAN-002,Flour,tonne,Pantry,,
				PAN-003,Sugar,KG,,12345,"1,200.00"
				PAN-001,Rice again,KG,,,
				""").andExpect(status().isCreated())
			.andExpect(jsonPath("$.rowCount").value(5))
			.andExpect(jsonPath("$.suggested.sku").value("Item Code"))
			.andExpect(jsonPath("$.suggested.name").value("Product Name"))
			.andExpect(jsonPath("$.suggested.unit").value("UOM"))
			.andExpect(jsonPath("$.suggested.barcode").value("EAN"))
			.andExpect(jsonPath("$.suggested.unitCost").value("Cost"))
			.andExpect(jsonPath("$.sample[0][1]").value("Rice"))
			.andReturn(), "$.id");

		validate(id, "{\"mapping\": {\"sku\": \"Item Code\"}}").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("name"));
		validate(id, """
				{"mapping": {"sku": "Item Code", "name": "Product Name", "unit": "UOM", "category": "Category",
				 "barcode": "EAN", "unitCost": "Cost"}}
				""").andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("VALIDATED"))
			.andExpect(jsonPath("$.validRows").value(1))
			.andExpect(jsonPath("$.errorRows").value(4))
			.andExpect(jsonPath("$.duplicateRows").value(2));
		getAs(owner, "/api/v1/imports/" + id + "/errors").andExpect(jsonPath("$.totalItems").value(5))
			.andExpect(jsonPath("$.items[0].row").value(3))
			.andExpect(jsonPath("$.items[0].message").value("A product with this SKU already exists."))
			.andExpect(jsonPath("$.items[1].row").value(4))
			.andExpect(jsonPath("$.items[1].value").value("tonne"))
			.andExpect(jsonPath("$.items[2].field").value("barcode"))
			.andExpect(jsonPath("$.items[3].message").value(containsString("without thousands separators")))
			.andExpect(jsonPath("$.items[4].message").value("This SKU appears earlier in the file."));
		getAs(owner, "/api/v1/imports/" + id + "/errors.csv").andExpect(status().isOk())
			.andExpect(content().string(containsString("4,\"unit\",\"tonne\"")));

		// Nothing has been saved yet, and the problems block the commit unless skipping is chosen.
		getAs(owner, "/api/v1/products").andExpect(jsonPath("$.totalItems").value(1));
		commit(id, false).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("rows_have_problems"));
		commit(id, true).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("COMMITTED"))
			.andExpect(jsonPath("$.skippedRows").value(4));
		getAs(owner, "/api/v1/products?q=PAN-001").andExpect(jsonPath("$.items[0].unit").value("KG"))
			.andExpect(jsonPath("$.items[0].category.name").value("Pantry"))
			.andExpect(jsonPath("$.items[0].unitCost").value("1.2000"));
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("import.committed"))
			.andExpect(jsonPath("$.items[0].details.skipped").value(4));

		// Undoing archives what it created; it can't be undone twice.
		postAs(owner, "/api/v1/imports/" + id + "/undo", "{}").andExpect(jsonPath("$.status").value("UNDONE"));
		getAs(owner, "/api/v1/products?q=PAN-001").andExpect(jsonPath("$.totalItems").value(0));
		postAs(owner, "/api/v1/imports/" + id + "/undo", "{}").andExpect(status().isConflict());
	}

	@Test
	void openingStockIsPostedToTheLedgerAndUndoneOnlyWhileUntouched() throws Exception {
		products("sku,name,unit\nBEV-001,Water,CASE\nPAN-001,Rice,KG\n");
		String id = uploaded("OPENING_STOCK", "stock.csv", """
				sku,warehouse,quantity,unit_cost
				BEV-001,north,120,6.40
				PAN-001,NORTH,850.5,1.20
				BEV-001,EAST,10,
				PAN-001,SOUTH,1.2345,
				""");
		validate(id, "{\"mapping\": {\"sku\": \"sku\", \"warehouse\": \"warehouse\", \"quantity\": \"quantity\", \"unitCost\": \"unit_cost\"}}")
			.andExpect(jsonPath("$.validRows").value(2))
			.andExpect(jsonPath("$.errorRows").value(2));
		commit(id, true).andExpect(status().isOk());
		getAs(owner, "/api/v1/inventory/movements").andExpect(jsonPath("$.totalItems").value(2))
			.andExpect(jsonPath("$.items[0].reference").value("Opening stock (import)"));

		// A second opening-stock file for the same product and warehouse is a duplicate.
		String again = uploaded("OPENING_STOCK", "stock-2.csv", "sku,warehouse,quantity\nBEV-001,NORTH,5\n");
		validate(again, "{\"mapping\": {\"sku\": \"sku\", \"warehouse\": \"warehouse\", \"quantity\": \"quantity\"}}")
			.andExpect(jsonPath("$.duplicateRows").value(1));

		String water = json(getAs(owner, "/api/v1/products?q=BEV-001").andReturn(), "$.items[0].id");
		postAs(owner, "/api/v1/inventory/shipments", """
				{"productId": "%s", "warehouseId": "%s", "quantity": "100", "idempotencyKey": "%s"}
				""".formatted(water, north, UUID.randomUUID())).andExpect(status().isCreated());
		postAs(owner, "/api/v1/imports/" + id + "/undo", "{}").andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("stock_in_use"));
		getAs(owner, "/api/v1/inventory/check").andExpect(jsonPath("$.length()").value(0));
	}

	@Test
	void salesAreCheckedForDatesAndDuplicatesAndDontMoveStock() throws Exception {
		products("sku,name,unit\nBEV-001,Water,CASE\nPAN-001,Rice,KG\n");
		String future = LocalDate.now().plusDays(3).toString();
		String csv = """
				Date;SKU;Warehouse;Qty;Order
				31/10/2026;BEV-001;NORTH;24;INV-1
				01/11/2026;PAN-001;SOUTH;40.25;INV-2
				01/11/2026;BEV-001;NORTH;5;INV-2
				31/02/2026;BEV-001;NORTH;5;INV-3
				%s;BEV-001;NORTH;5;INV-4
				02/11/2026;BEV-001;NORTH;5;INV-1
				""".formatted(LocalDate.parse(future).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")));
		String id = uploaded("SALES", "pos-export.csv", csv);
		String mapping = """
				{"mapping": {"date": "Date", "sku": "SKU", "warehouse": "Warehouse", "quantity": "Qty", "reference": "Order"},
				 "dateFormat": "DMY", "source": "Shop tills"}
				""";
		validate(id, mapping).andExpect(jsonPath("$.validRows").value(3))
			.andExpect(jsonPath("$.errorRows").value(3))
			.andExpect(jsonPath("$.duplicateRows").value(1));
		commit(id, true).andExpect(status().isOk());
		getAs(owner, "/api/v1/sales").andExpect(jsonPath("$.totalItems").value(3))
			.andExpect(jsonPath("$.quantity").value("69.250"))
			.andExpect(jsonPath("$.items[0].source").value("Shop tills"))
			.andExpect(jsonPath("$.firstDay").value("2026-10-31"));
		getAs(owner, "/api/v1/inventory/movements").andExpect(jsonPath("$.totalItems").value(0));

		// The same file again is refused; a new file repeating an order number is caught row by row.
		String same = uploaded("SALES", "pos-export (1).csv", csv);
		validate(same, mapping).andExpect(jsonPath("$.duplicateRows").value(4));
		commit(same, true).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("file_already_imported"));

		postAs(owner, "/api/v1/imports/" + id + "/undo", "{}").andExpect(status().isOk());
		getAs(owner, "/api/v1/sales").andExpect(jsonPath("$.totalItems").value(0));
		// Once undone, the file may be imported again.
		String retry = uploaded("SALES", "pos-export.csv", csv);
		validate(retry, mapping).andExpect(jsonPath("$.validRows").value(3));
		commit(retry, true).andExpect(status().isOk());
	}

	@Test
	void unreadableFilesAreRefusedWithAReason() throws Exception {
		upload(owner, "SALES", "latin1.csv", new byte[] { 'd', 'a', 't', 'e', '\n', (byte) 0xE9, '\n' })
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("not_utf8"));
		upload(owner, "SALES", "empty.csv", "\n\n").andExpect(status().isBadRequest());
		upload(owner, "SALES", "twice.csv", "date,Date\n1,2\n").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("duplicate_headers"));
		upload(owner, "SALES", "bom.csv", "﻿date,sku\n2026-01-01,X\n").andExpect(status().isCreated())
			.andExpect(jsonPath("$.headers[0]").value("date"));
	}

	@Test
	void rolesDecideWhatCanBeImportedAndOrganisationsStayApart() throws Exception {
		Cookie planner = addMember(owner, "Sara Planner", "sara@example.test", "DEMAND_PLANNER");
		upload(planner, "SALES", "sales.csv", "date,sku\n").andExpect(status().isCreated());
		upload(planner, "PRODUCTS", "products.csv", "sku,name\n").andExpect(status().isForbidden());
		upload(planner, "OPENING_STOCK", "stock.csv", "sku,warehouse\n").andExpect(status().isForbidden());
		Cookie analyst = addMember(owner, "An Alyst", "an@example.test", "ANALYST");
		upload(analyst, "SALES", "sales.csv", "date,sku\n").andExpect(status().isForbidden());
		getAs(analyst, "/api/v1/imports").andExpect(status().isOk());

		String id = uploaded("SALES", "sales.csv", "date,sku\n");
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/imports/" + id).andExpect(status().isNotFound());
		postAs(rival, "/api/v1/imports/" + id + "/commit", "{}").andExpect(status().isNotFound());
		assertThat(jdbc.sql("SELECT count(*) FROM import_batch").query(Integer.class).single()).isEqualTo(2);
	}
}
