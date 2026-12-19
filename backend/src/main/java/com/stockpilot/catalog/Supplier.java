package com.stockpilot.catalog;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "supplier")
public class Supplier {

	record Details(String name, String contactName, String email, String phone, String website, String addressLine1,
			String city, String countryCode, int defaultLeadTimeDays, String notes) {
	}

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private String name;

	private String contactName;

	private String email;

	private String phone;

	private String website;

	private String addressLine1;

	private String city;

	private String countryCode;

	private int defaultLeadTimeDays;

	private String notes;

	private Instant archivedAt;

	private Instant createdAt;

	private Instant updatedAt;

	protected Supplier() {
	}

	Supplier(UUID organizationId) {
		this.organizationId = organizationId;
		this.createdAt = Instant.now();
	}

	void update(Details d) {
		this.name = d.name();
		this.contactName = d.contactName();
		this.email = d.email();
		this.phone = d.phone();
		this.website = d.website();
		this.addressLine1 = d.addressLine1();
		this.city = d.city();
		this.countryCode = d.countryCode();
		this.defaultLeadTimeDays = d.defaultLeadTimeDays();
		this.notes = d.notes();
		this.updatedAt = Instant.now();
	}

	Details details() {
		return new Details(name, contactName, email, phone, website, addressLine1, city, countryCode,
				defaultLeadTimeDays, notes);
	}

	void setArchived(boolean archived) {
		this.archivedAt = archived ? Instant.now() : null;
		this.updatedAt = Instant.now();
	}

	public UUID getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public int getDefaultLeadTimeDays() {
		return defaultLeadTimeDays;
	}

	public boolean isArchived() {
		return archivedAt != null;
	}
}
