package com.stockpilot;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.stockpilot.identity.AuthRateLimits;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Starts the whole application against the real PostgreSQL test database, which is emptied
 * before each test. Properties set here beat environment variables, so a developer's own
 * settings cannot change test results.
 */
@SpringBootTest(properties = { "app.web-origin=https://web.example.test", "app.version=0123456789abcdef",
		"app.dev-mailbox=true", "app.registration-enabled=true", "app.scheduling=false",
		"app.jobs.secret=test-job-secret", "app.forecasting.async=false" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTest {

	protected static final String PASSWORD = "correct horse battery";

	private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]+)");

	@Autowired
	protected MockMvc mvc;

	@Autowired
	protected JdbcClient jdbc;

	@Autowired
	private AuthRateLimits limits;

	@BeforeEach
	void emptyDatabase() {
		jdbc.sql("""
				TRUNCATE goods_receipt_line, goods_receipt, purchase_order_line, purchase_order, purchase_order_sequence, reorder_recommendation, replenishment_run, replenishment_policy, replenishment_settings, forecast_value, forecast_series, forecast_run, sales_transaction, import_row_error, import_created, import_batch, inventory_movement, inventory_balance, stock_transfer, reservation, supplier_product, location, warehouse, supplier, product, product_category, audit_event, email_message, password_reset_token, invitation, organization_logo, membership,
				         app_user, organization, spring_session_attributes, spring_session CASCADE
				""").update();
		limits.resetAll();
	}

	/** Registers a new organisation and returns its owner's session cookie. */
	protected Cookie register(String organization, String name, String email) throws Exception {
		MvcResult result = send(post("/api/v1/auth/register"), null, """
				{"organizationName": "%s", "fullName": "%s", "email": "%s", "password": "%s"}
				""".formatted(organization, name, email, PASSWORD)).andExpect(status().isCreated()).andReturn();
		return sessionCookie(result);
	}

	protected Cookie login(String email, String password) throws Exception {
		MvcResult result = send(post("/api/v1/auth/login"), null, """
				{"email": "%s", "password": "%s"}
				""".formatted(email, password)).andExpect(status().isOk()).andReturn();
		return sessionCookie(result);
	}

	/** Invites someone and has them accept as a new user. Returns their session cookie. */
	protected Cookie addMember(Cookie owner, String name, String email, String role) throws Exception {
		send(post("/api/v1/invitations"), owner, """
				{"email": "%s", "role": "%s"}
				""".formatted(email, role)).andExpect(status().isCreated());
		MvcResult result = send(post("/api/v1/invitations/accept"), null, """
				{"token": "%s", "fullName": "%s", "password": "%s"}
				""".formatted(lastTokenSentTo(email), name, PASSWORD)).andExpect(status().isOk()).andReturn();
		return sessionCookie(result);
	}

	protected String membershipIdOf(String email) {
		return jdbc.sql("""
				SELECT m.id::text FROM membership m JOIN app_user u ON u.id = m.user_id WHERE u.email = :email
				""").param("email", email).query(String.class).single();
	}

	protected ResultActions send(MockHttpServletRequestBuilder request, Cookie session, String json)
			throws Exception {
		request.with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json);
		if (session != null) {
			request.cookie(session);
		}
		return mvc.perform(request);
	}

	protected ResultActions putAs(Cookie session, String url, String json) throws Exception {
		return send(put(url), session, json);
	}

	protected ResultActions postAs(Cookie session, String url, String json) throws Exception {
		return send(post(url), session, json);
	}

	protected ResultActions getAs(Cookie session, String url) throws Exception {
		return mvc.perform(get(url).cookie(session));
	}

	protected ResultActions patchAs(Cookie session, String url, String json) throws Exception {
		return send(patch(url), session, json);
	}

	protected ResultActions deleteAs(Cookie session, String url) throws Exception {
		return mvc.perform(delete(url).with(csrf()).cookie(session));
	}

	/** The token from the latest link emailed to this address. */
	protected String lastTokenSentTo(String email) {
		String body = jdbc.sql("""
				SELECT body_text FROM email_message WHERE to_address = :to ORDER BY created_at DESC LIMIT 1
				""").param("to", email).query(String.class).single();
		Matcher matcher = TOKEN.matcher(body);
		if (!matcher.find()) {
			throw new AssertionError("No link in email to " + email);
		}
		return matcher.group(1);
	}

	protected static String json(MvcResult result, String path) throws Exception {
		return JsonPath.read(result.getResponse().getContentAsString(), path).toString();
	}

	protected static Cookie sessionCookie(MvcResult result) {
		Cookie cookie = result.getResponse().getCookie("SP_SESSION");
		if (cookie == null) {
			throw new AssertionError("No session cookie was set");
		}
		return cookie;
	}
}
