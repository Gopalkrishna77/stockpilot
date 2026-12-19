package com.stockpilot.warehouse;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class WarehouseTest extends IntegrationTest {

	Cookie owner;

	@BeforeEach
	void setUp() throws Exception {
		owner = register("Acme Foods", "Ada Owner", "ada@example.test");
	}

	String warehouse(String code) throws Exception {
		return json(postAs(owner, "/api/v1/warehouses", """
				{"code": "%s", "name": "Depot %s", "city": "Springfield", "countryCode": "US"}
				""".formatted(code, code)).andExpect(status().isCreated()).andReturn(), "$.id");
	}

	@Test
	void codesAreUpperCaseAndUnique() throws Exception {
		postAs(owner, "/api/v1/warehouses", "{\"code\": \"north\", \"name\": \"North Depot\"}")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.code").value("NORTH"))
			.andExpect(jsonPath("$.allowNegativeStock").value(false));
		postAs(owner, "/api/v1/warehouses", "{\"code\": \"NORTH\", \"name\": \"Another\"}")
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.errors[0].field").value("code"));
		postAs(owner, "/api/v1/warehouses", "{\"code\": \"TOO-LONG-CODE\", \"name\": \"X\"}")
			.andExpect(status().isBadRequest());
	}

	@Test
	void binsAreAddedRenamedAndArchived() throws Exception {
		String north = warehouse("NORTH");
		postAs(owner, "/api/v1/warehouses/" + north + "/locations", "{\"code\": \"a-01\", \"description\": \"Aisle A\"}")
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.locations[0].code").value("A-01"));
		postAs(owner, "/api/v1/warehouses/" + north + "/locations", "{\"code\": \"A-01\"}")
			.andExpect(status().isConflict());
		// The same code is fine in another warehouse.
		String south = warehouse("SOUTH");
		postAs(owner, "/api/v1/warehouses/" + south + "/locations", "{\"code\": \"A-01\"}").andExpect(status().isCreated());

		String bin = json(getAs(owner, "/api/v1/warehouses/" + north).andReturn(), "$.locations[0].id");
		putAs(owner, "/api/v1/warehouses/%s/locations/%s".formatted(north, bin), "{\"code\": \"A-01\", \"archived\": true}")
			.andExpect(jsonPath("$.locations[0].archived").value(true));
		getAs(owner, "/api/v1/warehouses").andExpect(jsonPath("$[0].code").value("NORTH"))
			.andExpect(jsonPath("$[0].locations").value(0));
		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("location.archived"));
		// Another warehouse's bin can't be reached through this one.
		putAs(owner, "/api/v1/warehouses/%s/locations/%s".formatted(south, bin), "{\"code\": \"Z\"}")
			.andExpect(status().isNotFound());
	}

	@Test
	void onlyCatalogRolesChangeWarehousesAndOtherOrganisationsSeeNothing() throws Exception {
		String north = warehouse("NORTH");
		Cookie operator = addMember(owner, "Op Erator", "op@example.test", "WAREHOUSE_OPERATOR");
		getAs(operator, "/api/v1/warehouses/" + north).andExpect(status().isOk())
			.andExpect(jsonPath("$.editable").value(false));
		putAs(operator, "/api/v1/warehouses/" + north, "{\"code\": \"NORTH\", \"name\": \"Mine\"}")
			.andExpect(status().isForbidden());

		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/warehouses").andExpect(jsonPath("$.length()").value(0));
		getAs(rival, "/api/v1/warehouses/" + north).andExpect(status().isNotFound());
	}
}
