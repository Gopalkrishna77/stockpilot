package com.stockpilot.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class DemoTest extends IntegrationTest {

	@Autowired
	DemoSandboxes sandboxes;

	@Autowired
	DemoController controller;

	@Autowired
	TransactionTemplate transactions;

	@BeforeEach
	void resetLimits() {
		controller.resetLimits();
	}

	Cookie startDemo() throws Exception {
		return sessionCookie(send(post("/api/v1/demo/start"), null, "{}").andExpect(status().isNoContent()).andReturn());
	}

	UUID organizationOf(Cookie session) throws Exception {
		return UUID.fromString(json(getAs(session, "/api/v1/auth/me").andReturn(), "$.organization.id"));
	}

	@Test
	void aVisitorGetsAFullSandboxOfTheirOwn() throws Exception {
		Cookie visitor = startDemo();

		getAs(visitor, "/api/v1/auth/me").andExpect(status().isOk())
			.andExpect(jsonPath("$.user.fullName").value("Demo Visitor"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.organization.name").value("Greenleaf Wholesale Foods"))
			.andExpect(jsonPath("$.organization.demoExpiresAt").isNotEmpty());
		getAs(visitor, "/api/v1/organization").andExpect(jsonPath("$.profile.defaultCurrency").value("USD"));
		getAs(visitor, "/api/v1/members").andExpect(jsonPath("$.items.length()").value(6));
		getAs(visitor, "/api/v1/emails").andExpect(status().isOk());
		getAs(visitor, "/api/v1/products?size=100").andExpect(jsonPath("$.totalItems").value(63));
		getAs(visitor, "/api/v1/suppliers").andExpect(jsonPath("$.totalItems").value(9));
		getAs(visitor, "/api/v1/warehouses").andExpect(jsonPath("$.length()").value(2));
		getAs(visitor, "/api/v1/inventory/transfers").andExpect(jsonPath("$.length()").value(1));
		getAs(visitor, "/api/v1/inventory/reservations").andExpect(jsonPath("$.length()").value(2));
		getAs(visitor, "/api/v1/inventory/check").andExpect(jsonPath("$.length()").value(0));
		getAs(visitor, "/api/v1/imports").andExpect(jsonPath("$[0].fileName").value("greenleaf-sales-history.csv"))
			.andExpect(jsonPath("$[0].status").value("COMMITTED"))
			.andExpect(jsonPath("$[0].rowCount").value(org.hamcrest.Matchers.greaterThan(10000)));
		getAs(visitor, "/api/v1/forecasts").andExpect(jsonPath("$[0].status").value("DONE"))
			.andExpect(jsonPath("$[0].methods[*].method").value(org.hamcrest.Matchers.hasItem("HOLT_WINTERS")));
		getAs(visitor, "/api/v1/replenishment/runs/latest").andExpect(status().isOk())
			.andExpect(jsonPath("$.statuses.ORDER").value(org.hamcrest.Matchers.greaterThan(0)));
		getAs(visitor, "/api/v1/sales?size=1").andExpect(jsonPath("$.totalItems").value(org.hamcrest.Matchers.greaterThan(10000)));
		// One of the gaps in the South Depot was filled by a delivery against a purchase order.
		getAs(visitor, "/api/v1/inventory/balances?outOfStock=true").andExpect(jsonPath("$.totalItems").value(6));
		getAs(visitor, "/api/v1/purchase-orders?status=ALL").andExpect(jsonPath("$.totalItems").value(7));
		getAs(visitor, "/api/v1/purchase-orders/summary").andExpect(jsonPath("$.drafts").value(1))
			.andExpect(jsonPath("$.approved").value(1))
			.andExpect(jsonPath("$.awaiting").value(3))
			.andExpect(jsonPath("$.late").value(1));
		getAs(visitor, "/api/v1/purchase-orders/lead-times").andExpect(jsonPath("$.length()").value(3));
		// Every product has exactly one preferred supplier.
		org.assertj.core.api.Assertions.assertThat(jdbc.sql("""
				SELECT count(*) FROM product p WHERE p.organization_id = :org
				  AND (SELECT count(*) FROM supplier_product sp WHERE sp.product_id = p.id AND sp.preferred) <> 1
				""").param("org", organizationOf(visitor)).query(Integer.class).single()).isZero();
		getAs(visitor, "/api/v1/audit-events").andExpect(status().isOk());

		// A second visitor sees only their own sandbox.
		Cookie other = startDemo();
		assertThat(organizationOf(other)).isNotEqualTo(organizationOf(visitor));
	}

	@Test
	void demoPeopleCannotSignInWithAPassword() throws Exception {
		Cookie visitor = startDemo();
		String email = json(getAs(visitor, "/api/v1/auth/me").andReturn(), "$.user.email");
		assertThat(email).endsWith("@demo.stockpilot.invalid");
		send(post("/api/v1/auth/login"), null, """
				{"email": "%s", "password": "%s"}
				""".formatted(email, PASSWORD)).andExpect(status().isUnauthorized());
	}

	@Test
	void expiredSandboxesAreDeletedCompletelyAndNothingElseIs() throws Exception {
		Cookie real = register("Acme", "Ada Owner", "ada@example.test");
		Cookie visitor = startDemo();
		UUID demo = organizationOf(visitor);
		Cookie keeper = startDemo();

		jdbc.sql("UPDATE organization SET demo_expires_at = now() - interval '1 minute' WHERE id = :id")
			.param("id", demo)
			.update();
		assertThat(sandboxes.deleteExpired()).isEqualTo(1);

		assertThat(jdbc.sql("SELECT count(*) FROM organization WHERE id = :id").param("id", demo).query(Integer.class)
			.single()).isZero();
		assertThat(jdbc.sql("SELECT count(*) FROM app_user WHERE email LIKE '%.invalid'").query(Integer.class).single())
			.isEqualTo(6);
		getAs(visitor, "/api/v1/auth/me").andExpect(status().isUnauthorized());
		getAs(real, "/api/v1/auth/me").andExpect(status().isOk());
		getAs(keeper, "/api/v1/members").andExpect(jsonPath("$.items.length()").value(6));
	}

	@Test
	void theDatabaseStillRefusesToDeleteRealOrganisationsRecords() throws Exception {
		Cookie real = register("Acme", "Ada Owner", "ada@example.test");
		UUID realOrg = organizationOf(real);
		UUID demo = organizationOf(startDemo());

		// The clean-up refuses anything not marked as a demo.
		assertThatThrownBy(() -> transactions.executeWithoutResult(s -> sandboxes.delete(realOrg)))
			.isInstanceOf(IllegalArgumentException.class);
		// Naming one organisation for deletion does not unlock another's audit log.
		assertThatThrownBy(() -> transactions.executeWithoutResult(s -> {
			jdbc.sql("SELECT set_config('app.purge_organization', :org, true)").param("org", demo.toString())
				.query()
				.singleRow();
			jdbc.sql("DELETE FROM audit_event WHERE organization_id = :org").param("org", realOrg).update();
		})).hasMessageContaining("audit events cannot be changed or deleted");
		// And edits stay impossible even inside a sandbox being deleted.
		assertThatThrownBy(() -> transactions.executeWithoutResult(s -> {
			jdbc.sql("SELECT set_config('app.purge_organization', :org, true)").param("org", demo.toString())
				.query()
				.singleRow();
			jdbc.sql("UPDATE audit_event SET action = 'x' WHERE organization_id = :org").param("org", demo).update();
		})).hasMessageContaining("audit events cannot be changed or deleted");
	}

	@Test
	void demoStartsAreLimitedPerAddress() throws Exception {
		for (int i = 0; i < 10; i++) {
			startDemo();
		}
		send(post("/api/v1/demo/start"), null, "{}").andExpect(status().isTooManyRequests());
	}

	@Test
	void statusTellsTheWebAppWhatIsOn() throws Exception {
		mvc.perform(get("/api/v1/status"))
			.andExpect(jsonPath("$.features.registration").value(true))
			.andExpect(jsonPath("$.features.demo").value(true));
	}
}
