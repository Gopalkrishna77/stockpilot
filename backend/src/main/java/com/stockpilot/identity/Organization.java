package com.stockpilot.identity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "organization")
public class Organization {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private String name;

	private Instant createdAt;

	private Instant updatedAt;

	private String legalName;

	private String email;

	private String phone;

	private String website;

	private String taxNumber;

	private String addressLine1;

	private String addressLine2;

	private String city;

	private String region;

	private String postalCode;

	private String countryCode;

	private String defaultCurrency = "USD";

	private String timeZone = "UTC";

	private String purchaseOrderPrefix = "PO-";

	/** Set only on sandboxes of the public demo, by {@link DemoAccounts}. */
	@jakarta.persistence.Column(insertable = false, updatable = false)
	private Instant demoExpiresAt;

	protected Organization() {
	}

	void updateProfile(OrganizationProfile p) {
		this.name = p.name();
		this.legalName = p.legalName();
		this.email = p.email();
		this.phone = p.phone();
		this.website = p.website();
		this.taxNumber = p.taxNumber();
		this.addressLine1 = p.addressLine1();
		this.addressLine2 = p.addressLine2();
		this.city = p.city();
		this.region = p.region();
		this.postalCode = p.postalCode();
		this.countryCode = p.countryCode();
		this.defaultCurrency = p.defaultCurrency();
		this.timeZone = p.timeZone();
		this.purchaseOrderPrefix = p.purchaseOrderPrefix();
		this.updatedAt = Instant.now();
	}

	public OrganizationProfile profile() {
		return new OrganizationProfile(name, legalName, email, phone, website, taxNumber, addressLine1, addressLine2,
				city, region, postalCode, countryCode, defaultCurrency, timeZone, purchaseOrderPrefix);
	}

	Organization(String name) {
		this.name = name;
		this.createdAt = Instant.now();
	}

	public UUID getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public Instant getDemoExpiresAt() {
		return demoExpiresAt;
	}
}
