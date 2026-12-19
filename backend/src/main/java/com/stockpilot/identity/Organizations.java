package com.stockpilot.identity;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Read access to organisations for other modules. */
@Component
public class Organizations {

	private final OrganizationRepository organizations;
	private final LogoStore logos;

	Organizations(OrganizationRepository organizations, LogoStore logos) {
		this.organizations = organizations;
		this.logos = logos;
	}

	@Transactional(readOnly = true)
	public OrganizationProfile profile(UUID organizationId) {
		return organizations.findById(organizationId).orElseThrow().profile();
	}

	/** Today's date where the organisation is. Sales weeks and reports follow it. */
	@Transactional(readOnly = true)
	public LocalDate today(UUID organizationId) {
		return LocalDate.now(ZoneId.of(profile(organizationId).timeZone()));
	}

	public java.util.Optional<byte[]> logo(UUID organizationId) {
		return logos.read(organizationId);
	}
}
