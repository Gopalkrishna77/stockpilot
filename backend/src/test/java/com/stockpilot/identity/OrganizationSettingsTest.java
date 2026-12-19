package com.stockpilot.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

import com.stockpilot.IntegrationTest;

import jakarta.servlet.http.Cookie;

class OrganizationSettingsTest extends IntegrationTest {

	static final String PROFILE = """
			{"name": "Acme Foods", "legalName": "Acme Foods Limited", "email": "orders@acme.test",
			 "phone": "+44 20 7946 0000", "taxNumber": "GB123456789", "addressLine1": "12 Dock Road",
			 "city": "Leeds", "postalCode": "LS1 4AP", "countryCode": "GB",
			 "defaultCurrency": "GBP", "timeZone": "Europe/London", "purchaseOrderPrefix": "ACM-"}
			""";

	Cookie owner;

	@BeforeEach
	void createOrganisation() throws Exception {
		owner = register("Acme", "Ada Owner", "ada@example.test");
	}

	@Test
	void newOrganisationsStartWithSensibleDefaults() throws Exception {
		getAs(owner, "/api/v1/organization").andExpect(status().isOk())
			.andExpect(jsonPath("$.profile.name").value("Acme"))
			.andExpect(jsonPath("$.profile.defaultCurrency").value("USD"))
			.andExpect(jsonPath("$.profile.timeZone").value("UTC"))
			.andExpect(jsonPath("$.profile.purchaseOrderPrefix").value("PO-"))
			.andExpect(jsonPath("$.hasLogo").value(false));
	}

	@Test
	void ownersCanUpdateTheProfileAndTheChangeIsAudited() throws Exception {
		putAs(owner, "/api/v1/organization", PROFILE).andExpect(status().isOk())
			.andExpect(jsonPath("$.profile.legalName").value("Acme Foods Limited"))
			.andExpect(jsonPath("$.profile.purchaseOrderPrefix").value("ACM-"));

		getAs(owner, "/api/v1/audit-events?size=1").andExpect(jsonPath("$.items[0].action").value("organization.updated"))
			.andExpect(jsonPath("$.items[0].details.fields").value(org.hamcrest.Matchers.hasItems("name", "legalName",
					"purchaseOrderPrefix")));
		// Saving again with no change records nothing new.
		long before = jdbc.sql("SELECT count(*) FROM audit_event").query(Long.class).single();
		putAs(owner, "/api/v1/organization", PROFILE).andExpect(status().isOk());
		assertThat(jdbc.sql("SELECT count(*) FROM audit_event").query(Long.class).single()).isEqualTo(before);
	}

	@Test
	void otherRolesCanReadButNotChangeIt() throws Exception {
		Cookie manager = addMember(owner, "In Ventory", "in@example.test", "INVENTORY_MANAGER");
		getAs(manager, "/api/v1/organization").andExpect(status().isOk());
		putAs(manager, "/api/v1/organization", PROFILE).andExpect(status().isForbidden());
	}

	@Test
	void unknownCountriesCurrenciesAndTimeZonesAreRejected() throws Exception {
		putAs(owner, "/api/v1/organization", """
				{"name": "Acme", "countryCode": "XX", "defaultCurrency": "ABC", "timeZone": "Mars/Base",
				 "purchaseOrderPrefix": "PO 1!"}
				""")
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.errors[?(@.field == 'countryCode')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'defaultCurrency')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'timeZone')]").exists())
			.andExpect(jsonPath("$.errors[?(@.field == 'purchaseOrderPrefix')]").exists());
	}

	@Test
	void referenceListsMatchWhatTheServerAccepts() throws Exception {
		getAs(owner, "/api/v1/reference").andExpect(status().isOk())
			.andExpect(jsonPath("$.countries[?(@.code == 'IN')].name").value("India"))
			.andExpect(jsonPath("$.currencies[?(@.code == 'INR')]").exists())
			.andExpect(jsonPath("$.timeZones[?(@ == 'Asia/Kolkata')]").exists());
	}

	@Test
	void aLogoIsCheckedShrunkAndStoredAsPng() throws Exception {
		uploadLogo(owner, image(1600, 400, "jpeg"), "logo.jpg").andExpect(status().isNoContent());

		byte[] stored = getAs(owner, "/api/v1/organization/logo").andExpect(status().isOk())
			.andExpect(content().contentType(MediaType.IMAGE_PNG))
			.andReturn()
			.getResponse()
			.getContentAsByteArray();
		BufferedImage result = ImageIO.read(new ByteArrayInputStream(stored));
		assertThat(result.getWidth()).isEqualTo(800);
		assertThat(result.getHeight()).isEqualTo(200);
		getAs(owner, "/api/v1/organization").andExpect(jsonPath("$.hasLogo").value(true));

		deleteAs(owner, "/api/v1/organization/logo").andExpect(status().isNoContent());
		getAs(owner, "/api/v1/organization/logo").andExpect(status().isNotFound());
	}

	@Test
	void filesThatAreNotSafeImagesAreRefused() throws Exception {
		uploadLogo(owner, "<svg onload=alert(1)>".getBytes(), "logo.png").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("invalid_image"));
		uploadLogo(owner, image(5000, 10, "png"), "wide.png").andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("invalid_image"));
		uploadLogo(owner, new byte[290 * 1024], "huge.png").andExpect(status().isPayloadTooLarge());
	}

	@Test
	void onlySettingsRolesChangeTheLogoAndEachOrganisationSeesOnlyItsOwn() throws Exception {
		Cookie accountant = addMember(owner, "An Alyst", "an@example.test", "ANALYST");
		uploadLogo(accountant, image(100, 100, "png"), "logo.png").andExpect(status().isForbidden());

		uploadLogo(owner, image(100, 100, "png"), "logo.png").andExpect(status().isNoContent());
		getAs(accountant, "/api/v1/organization/logo").andExpect(status().isOk());
		Cookie rival = register("Rival", "Rex", "rex@example.test");
		getAs(rival, "/api/v1/organization/logo").andExpect(status().isNotFound());
	}

	private ResultActions uploadLogo(Cookie session, byte[] bytes, String name) throws Exception {
		return mvc.perform(multipart(HttpMethod.PUT, "/api/v1/organization/logo")
			.file(new MockMultipartFile("file", name, "application/octet-stream", bytes))
			.with(csrf())
			.cookie(session));
	}

	private static byte[] image(int width, int height, String format) throws Exception {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ImageIO.write(image, format, out);
		return out.toByteArray();
	}
}
