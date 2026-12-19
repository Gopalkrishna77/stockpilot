package com.stockpilot.warehouse;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "warehouse")
public class Warehouse {

	record Details(String code, String name, String addressLine1, String city, String region, String postalCode,
			String countryCode, boolean allowNegativeStock) {
	}

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private String code;

	private String name;

	private String addressLine1;

	private String city;

	private String region;

	private String postalCode;

	private String countryCode;

	private boolean allowNegativeStock;

	private Instant archivedAt;

	private Instant createdAt;

	private Instant updatedAt;

	protected Warehouse() {
	}

	Warehouse(UUID organizationId) {
		this.organizationId = organizationId;
		this.createdAt = Instant.now();
	}

	void update(Details d) {
		this.code = d.code();
		this.name = d.name();
		this.addressLine1 = d.addressLine1();
		this.city = d.city();
		this.region = d.region();
		this.postalCode = d.postalCode();
		this.countryCode = d.countryCode();
		this.allowNegativeStock = d.allowNegativeStock();
		this.updatedAt = Instant.now();
	}

	Details details() {
		return new Details(code, name, addressLine1, city, region, postalCode, countryCode, allowNegativeStock);
	}

	void setArchived(boolean archived) {
		this.archivedAt = archived ? Instant.now() : null;
		this.updatedAt = Instant.now();
	}

	public UUID getId() {
		return id;
	}

	public String getCode() {
		return code;
	}

	public String getName() {
		return name;
	}

	public boolean allowsNegativeStock() {
		return allowNegativeStock;
	}

	public boolean isArchived() {
		return archivedAt != null;
	}
}
