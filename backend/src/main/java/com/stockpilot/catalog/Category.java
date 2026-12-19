package com.stockpilot.catalog;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "product_category")
class Category {

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private String name;

	private Instant createdAt;

	protected Category() {
	}

	Category(UUID organizationId, String name) {
		this.organizationId = organizationId;
		this.name = name;
		this.createdAt = Instant.now();
	}

	void rename(String name) {
		this.name = name;
	}

	UUID getId() {
		return id;
	}

	String getName() {
		return name;
	}
}
