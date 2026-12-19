package com.stockpilot.identity;

import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.Text;
import com.stockpilot.shared.validation.IsoCountry;
import com.stockpilot.shared.validation.IsoCurrency;
import com.stockpilot.shared.validation.TimeZoneId;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The organisation's own details and logo. Everyone can read them; roles with settings access can change them. */
@RestController
class OrganizationController {

	record ProfileRequest(
			@NotBlank(message = "Enter the organisation's name.") @Size(max = 120, message = "Use 120 characters or fewer.") String name,
			@Size(max = 200, message = "Use 200 characters or fewer.") String legalName,
			@Email(message = "Enter a valid email address.") @Size(max = 254) String email,
			@Size(max = 40, message = "Use 40 characters or fewer.") String phone,
			@Size(max = 200, message = "Use 200 characters or fewer.") String website,
			@Size(max = 50, message = "Use 50 characters or fewer.") String taxNumber,
			@Size(max = 200, message = "Use 200 characters or fewer.") String addressLine1,
			@Size(max = 200, message = "Use 200 characters or fewer.") String addressLine2,
			@Size(max = 100, message = "Use 100 characters or fewer.") String city,
			@Size(max = 100, message = "Use 100 characters or fewer.") String region,
			@Size(max = 20, message = "Use 20 characters or fewer.") String postalCode,
			@IsoCountry String countryCode,
			@NotBlank(message = "Choose a currency.") @IsoCurrency String defaultCurrency,
			@NotBlank(message = "Choose a time zone.") @TimeZoneId String timeZone,
			@Pattern(regexp = "[A-Za-z0-9/-]{0,10}", message = "Use up to 10 letters, digits, - or /.") String purchaseOrderPrefix) {

		OrganizationProfile toProfile() {
			return new OrganizationProfile(name.strip(), Text.clean(legalName), Text.clean(email), Text.clean(phone),
					Text.clean(website), Text.clean(taxNumber), Text.clean(addressLine1), Text.clean(addressLine2),
					Text.clean(city), Text.clean(region), Text.clean(postalCode), Text.clean(countryCode),
					defaultCurrency, timeZone, purchaseOrderPrefix == null ? "PO-" : purchaseOrderPrefix.strip());
		}
	}

	record ProfileResponse(OrganizationProfile profile, boolean hasLogo) {
	}

	private final OrganizationRepository organizations;
	private final LogoStore logos;
	private final AuditLog audit;

	OrganizationController(OrganizationRepository organizations, LogoStore logos, AuditLog audit) {
		this.organizations = organizations;
		this.logos = logos;
		this.audit = audit;
	}

	@GetMapping("/api/v1/organization")
	@Transactional(readOnly = true)
	ProfileResponse get(CurrentMember member) {
		Organization organization = organizations.findById(member.organizationId()).orElseThrow();
		return new ProfileResponse(organization.profile(), logos.exists(member.organizationId()));
	}

	@PutMapping("/api/v1/organization")
	@Transactional
	ProfileResponse update(CurrentMember member, @Valid @RequestBody ProfileRequest body) {
		member.require(Permission.MANAGE_SETTINGS);
		Organization organization = organizations.findById(member.organizationId()).orElseThrow();
		OrganizationProfile before = organization.profile();
		OrganizationProfile after = body.toProfile();
		List<String> changed = changedFields(before, after);
		if (!changed.isEmpty()) {
			organization.updateProfile(after);
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("fields", changed);
			audit.record(member.organizationId(), member.userId(), "organization.updated", "organization",
					member.organizationId(), details);
		}
		return new ProfileResponse(organization.profile(), logos.exists(member.organizationId()));
	}

	@GetMapping("/api/v1/organization/logo")
	ResponseEntity<byte[]> logo(CurrentMember member) {
		byte[] png = logos.read(member.organizationId()).orElseThrow(() -> ApiException.notFound("Logo"));
		return ResponseEntity.ok()
			.contentType(MediaType.IMAGE_PNG)
			.cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePrivate())
			.body(png);
	}

	@PutMapping(path = "/api/v1/organization/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void uploadLogo(CurrentMember member, @RequestParam("file") MultipartFile file) throws IOException {
		member.require(Permission.MANAGE_SETTINGS);
		logos.save(member.organizationId(), file.getBytes());
		audit.record(member.organizationId(), member.userId(), "organization.logo_changed", "organization",
				member.organizationId(), Map.of());
	}

	@DeleteMapping("/api/v1/organization/logo")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void removeLogo(CurrentMember member) {
		member.require(Permission.MANAGE_SETTINGS);
		if (logos.delete(member.organizationId())) {
			audit.record(member.organizationId(), member.userId(), "organization.logo_removed", "organization",
					member.organizationId(), Map.of());
		}
	}

	/** Names of the fields that differ, for the audit log. Values are left out on purpose. */
	static List<String> changedFields(Record before, Record after) {
		var components = before.getClass().getRecordComponents();
		return java.util.Arrays.stream(components).filter(c -> {
			try {
				return !Objects.equals(c.getAccessor().invoke(before), c.getAccessor().invoke(after));
			}
			catch (ReflectiveOperationException ex) {
				throw new IllegalStateException(ex);
			}
		}).map(java.lang.reflect.RecordComponent::getName).toList();
	}
}
