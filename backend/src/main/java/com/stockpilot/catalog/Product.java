package com.stockpilot.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "product")
public class Product {

	/** Everything a person can edit about a product, as one value. */
	record Details(String sku, String name, UUID categoryId, Unit unit, String barcode, BigDecimal unitCost,
			String description) {
	}

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private String sku;

	private String name;

	private UUID categoryId;

	@Enumerated(EnumType.STRING)
	private Unit unit;

	private String barcode;

	private BigDecimal unitCost;

	private String description;

	private Instant archivedAt;

	private Instant createdAt;

	private Instant updatedAt;

	@Version
	private long version;

	protected Product() {
	}

	Product(UUID organizationId) {
		this.organizationId = organizationId;
		this.createdAt = Instant.now();
	}

	void update(Details d) {
		this.sku = d.sku();
		this.name = d.name();
		this.categoryId = d.categoryId();
		this.unit = d.unit();
		this.barcode = d.barcode();
		this.unitCost = d.unitCost();
		this.description = d.description();
		this.updatedAt = Instant.now();
	}

	Details details() {
		return new Details(sku, name, categoryId, unit, barcode, unitCost, description);
	}

	void setArchived(boolean archived) {
		this.archivedAt = archived ? Instant.now() : null;
		this.updatedAt = Instant.now();
	}

	public UUID getId() {
		return id;
	}

	public UUID getOrganizationId() {
		return organizationId;
	}

	public String getSku() {
		return sku;
	}

	public String getName() {
		return name;
	}

	public Unit getUnit() {
		return unit;
	}

	public BigDecimal getUnitCost() {
		return unitCost;
	}

	UUID getCategoryId() {
		return categoryId;
	}

	public boolean isArchived() {
		return archivedAt != null;
	}

	long getVersion() {
		return version;
	}

	Instant getCreatedAt() {
		return createdAt;
	}

	Instant getUpdatedAt() {
		return updatedAt;
	}
}
