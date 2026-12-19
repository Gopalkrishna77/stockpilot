package com.stockpilot.warehouse;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.UuidGenerator;

/** A bin or shelf inside a warehouse. */
@Entity
@Table(name = "location")
class Location {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private UUID warehouseId;

	private String code;

	private String description;

	private Instant archivedAt;

	private Instant createdAt;

	protected Location() {
	}

	Location(UUID organizationId, UUID warehouseId) {
		this.organizationId = organizationId;
		this.warehouseId = warehouseId;
		this.createdAt = Instant.now();
	}

	void update(String code, String description) {
		this.code = code;
		this.description = description;
	}

	void setArchived(boolean archived) {
		this.archivedAt = archived ? Instant.now() : null;
	}

	UUID getId() {
		return id;
	}

	UUID getWarehouseId() {
		return warehouseId;
	}

	String getCode() {
		return code;
	}

	String getDescription() {
		return description;
	}

	boolean isArchived() {
		return archivedAt != null;
	}
}
