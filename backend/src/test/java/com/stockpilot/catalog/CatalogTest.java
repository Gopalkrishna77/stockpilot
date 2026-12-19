package com.stockpilot.catalog;

import static org.hamcrest.Matchers.hasItems;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class CatalogTest extends IntegrationTest {

	Cookie owner;
	String drinks;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Foods", "Ada Owner", "ada@example.test");
		drinks = category("Drinks");
	}

	String category(String name) throws Exception {
		return json(postAs(owner, "/api/v1/categories", "{\"name\": \"%s\"}".formatted(name))
			.andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String product(String sku, String name, String unit) throws Exception {
		return json(postAs(owner, "/api/v1/products", """
				{"sku": "%s", "name": "%s", "categoryId": "%s", "unit": "%s", "unitCost": "6.40"}
				""".formatted(sku, name, drinks, unit)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	String supplier(String name) throws Exception {
		return json(postAs(owner, "/api/v1/suppliers", """
				{"name": "%s", "defaultLeadTimeDays": 5}
				""".formatted(name)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	@Test
	void productsAreCreatedSearchedAndFilteredByCategory() throws Exception {
		product("BEV-001", "Sparkling Water", "CASE");
		product("BEV-002", "Still Water", "CASE");
		String pantry = category("Pantry");
		postAs(owner, "/api/v1/products", """
				{"sku": "PAN-001", "name": "Rice", "categoryId": "%s", "unit": "KG", "barcode": "2000004200019"}
				""".formatted(pantry)).andExpect(status().isCreated())
			.andExpect(jsonPath("$.unit").value("KG"))
			.andExpect(jsonPath("$.category.name").value("Pantry"))
			.andExpect(jsonPath("$.unitCost").doesNotExist());

		getAs(owner, "/api/v1/products?q=water").andExpect(jsonPath("$.totalItems").value(2));
		getAs(owner, "/api/v1/products?q=2000004200019").andExpect(jsonPath("$.items[0].sku").value("PAN-001"));
		getAs(owner, "/api/v1/products?category=" + pantry).andExpect(jsonPath("$.totalItems").value(1));
		getAs(owner, "/api/v1/categories").andExpect(jsonPath("$[0].name").value("Drinks"))
			.andExpect(jsonPath("$[0].products").value(2));
	}

	@Test
	void skusAndBarcodesAreUniqueIgnoringCase() throws Exception {
		postAs(owner, "/api/v1/products", """
				{"sku": "BEV-001", "name": "Water", "unit": "CASE", "barcode": "2000004200019"}
				""").andExpect(status().isCreated());
		postAs(owner, "/api/v1/products", """
				{"sku": "bev-001", "name": "Other", "unit": "CASE"}
				""").andExpect(status().isConflict()).andExpect(jsonPath("$.errors[0].field").value("sku"));
		postAs(owner, "/api/v1/products", """
				{"sku": "BEV-002", "name": "Other", "unit": "CASE", "barcode": "2000004200019"}
				""").andExpect(status().isConflict()).andExpect(jsonPath("$.errors[0].field").value("barcode"));
		// Another organisation may reuse them.
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		postAs(rival, "/api/v1/products", """
				{"sku": "BEV-001", "name": "Water", "unit": "CASE", "barcode": "2000004200019"}
				""").andExpect(status().isCreated());
	}

	@Test
	void badValuesAreRefusedWithAReasonPerField() throws Exception {
		postAs(owner, "/api/v1/products", """
				{"sku": "has space", "name": "", "unit": "TONNE", "barcode": "12345", "unitCost": "-1"}
				""").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[*].field").value(hasItems("sku", "name", "barcode", "unitCost")));
		postAs(owner, "/api/v1/products", """
				{"sku": "X-1", "name": "Thing", "unit": "TONNE"}
				""").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("unit"));
		// A category from another organisation is unknown here.
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		String theirs = json(postAs(rival, "/api/v1/categories", "{\"name\": \"Theirs\"}").andReturn(), "$.id");
		postAs(owner, "/api/v1/products", """
				{"sku": "X-1", "name": "Thing", "unit": "EACH", "categoryId": "%s"}
				""".formatted(theirs)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[0].field").value("categoryId"));
	}

	@Test
	void editsAreAuditedAndStaleEditsRefused() throws Exception {
		String id = product("BEV-001", "Sparkling Water", "CASE");
		putAs(owner, "/api/v1/products/" + id, """
				{"sku": "BEV-001", "name": "Sparkling Water 12 × 500 ml", "categoryId": "%s", "unit": "CASE",
				 "unitCost": "6.9", "version": 0}
				""".formatted(drinks)).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("product.updated"))
			.andExpect(jsonPath("$.items[0].details.fields").value(hasItems("name", "unitCost")));
		putAs(owner, "/api/v1/products/" + id, """
				{"sku": "BEV-001", "name": "Old copy", "unit": "CASE", "version": 0}
				""").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("edited_elsewhere"));

		postAs(owner, "/api/v1/products/" + id + "/archive", "{}").andExpect(jsonPath("$.archived").value(true));
		getAs(owner, "/api/v1/products").andExpect(jsonPath("$.totalItems").value(0));
		getAs(owner, "/api/v1/products?archived=true").andExpect(jsonPath("$.totalItems").value(1));
	}

	@Test
	void categoriesInUseCannotBeDeletedAndNamesStayUnique() throws Exception {
		product("BEV-001", "Water", "CASE");
		deleteAs(owner, "/api/v1/categories/" + drinks).andExpect(status().isConflict());
		postAs(owner, "/api/v1/categories", "{\"name\": \"drinks\"}").andExpect(status().isConflict());
		String empty = category("Seasonal");
		deleteAs(owner, "/api/v1/categories/" + empty).andExpect(status().isNoContent());
	}

	@Test
	void orderQuantitiesFollowTheProductsUnit() throws Exception {
		String supplier = supplier("Riverbend Beverage Co.");
		String water = product("BEV-001", "Water", "CASE");
		String rice = product("PAN-001", "Rice", "KG");
		putAs(owner, "/api/v1/suppliers/%s/products/%s".formatted(supplier, water), """
				{"minOrderQty": "2.5", "orderMultiple": "1"}
				""").andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("minOrderQty"));
		putAs(owner, "/api/v1/suppliers/%s/products/%s".formatted(supplier, rice), """
				{"minOrderQty": "2.5", "orderMultiple": "0.5", "unitPrice": "1.2", "leadTimeDays": 9}
				""").andExpect(status().isOk())
			.andExpect(jsonPath("$.products[0].minOrderQty").value("2.500"))
			.andExpect(jsonPath("$.products[0].effectiveLeadTimeDays").value(9));
	}

	@Test
	void eachProductHasAtMostOnePreferredSupplier() throws Exception {
		String a = supplier("Riverbend Beverage Co.");
		String b = supplier("Northgate Cash & Carry");
		String water = product("BEV-001", "Water", "CASE");
		putAs(owner, "/api/v1/suppliers/%s/products/%s".formatted(a, water), """
				{"minOrderQty": "10", "orderMultiple": "5", "preferred": true}
				""").andExpect(status().isOk());
		putAs(owner, "/api/v1/suppliers/%s/products/%s".formatted(b, water), """
				{"minOrderQty": "1", "orderMultiple": "1", "preferred": true}
				""").andExpect(status().isOk());

		getAs(owner, "/api/v1/products/" + water).andExpect(jsonPath("$.suppliers.length()").value(2))
			.andExpect(jsonPath("$.suppliers[0].supplierName").value("Northgate Cash & Carry"))
			.andExpect(jsonPath("$.suppliers[0].preferred").value(true))
			.andExpect(jsonPath("$.suppliers[1].preferred").value(false))
			.andExpect(jsonPath("$.suppliers[1].effectiveLeadTimeDays").value(5));
		getAs(owner, "/api/v1/products").andExpect(jsonPath("$.items[0].preferredSupplier").value("Northgate Cash & Carry"));

		deleteAs(owner, "/api/v1/suppliers/%s/products/%s".formatted(b, water)).andExpect(status().isOk());
		getAs(owner, "/api/v1/products/" + water).andExpect(jsonPath("$.suppliers.length()").value(1));
	}

	@Test
	void rolesDecideWhoChangesProductsAndSuppliers() throws Exception {
		String water = product("BEV-001", "Water", "CASE");
		Cookie buyer = addMember(owner, "Bo Buyer", "bo@example.test", "PURCHASING");
		Cookie operator = addMember(owner, "Op Erator", "op@example.test", "WAREHOUSE_OPERATOR");

		getAs(buyer, "/api/v1/products/" + water).andExpect(status().isOk()).andExpect(jsonPath("$.editable").value(false));
		postAs(buyer, "/api/v1/products", "{\"sku\": \"X-1\", \"name\": \"X\", \"unit\": \"EACH\"}")
			.andExpect(status().isForbidden());
		String supplier = json(postAs(buyer, "/api/v1/suppliers", "{\"name\": \"Meadowfield\", \"defaultLeadTimeDays\": 2}")
			.andExpect(status().isCreated()).andReturn(), "$.id");
		putAs(operator, "/api/v1/suppliers/%s/products/%s".formatted(supplier, water), """
				{"minOrderQty": "1", "orderMultiple": "1"}
				""").andExpect(status().isForbidden());

		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/products/" + water).andExpect(status().isNotFound());
		getAs(rival, "/api/v1/suppliers/" + supplier).andExpect(status().isNotFound());
		putAs(rival, "/api/v1/categories/" + drinks, "{\"name\": \"Mine\"}").andExpect(status().isNotFound());
	}
}
