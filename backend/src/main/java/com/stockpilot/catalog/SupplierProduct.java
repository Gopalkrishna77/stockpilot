package com.stockpilot.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.UuidGenerator;

/** A product a supplier sells us, and on what terms. */
@Entity
@Table(name = "supplier_product")
class SupplierProduct {

	record Terms(String supplierSku, BigDecimal unitPrice, Integer leadTimeDays, BigDecimal minOrderQty,
			BigDecimal orderMultiple, boolean preferred) {
	}

	@Id
	@GeneratedValue
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	private UUID organizationId;

	private UUID supplierId;

	private UUID productId;

	private String supplierSku;

	private BigDecimal unitPrice;

	private Integer leadTimeDays;

	private BigDecimal minOrderQty;

	private BigDecimal orderMultiple;

	private boolean preferred;

	private Instant createdAt;

	private Instant updatedAt;

	protected SupplierProduct() {
	}

	SupplierProduct(UUID organizationId, UUID supplierId, UUID productId) {
		this.organizationId = organizationId;
		this.supplierId = supplierId;
		this.productId = productId;
		this.createdAt = Instant.now();
	}

	void update(Terms t) {
		this.supplierSku = t.supplierSku();
		this.unitPrice = t.unitPrice();
		this.leadTimeDays = t.leadTimeDays();
		this.minOrderQty = t.minOrderQty();
		this.orderMultiple = t.orderMultiple();
		this.preferred = t.preferred();
		this.updatedAt = Instant.now();
	}

	Terms terms() {
		return new Terms(supplierSku, unitPrice, leadTimeDays, minOrderQty, orderMultiple, preferred);
	}

	void notPreferred() {
		this.preferred = false;
		this.updatedAt = Instant.now();
	}

	UUID getId() {
		return id;
	}

	UUID getProductId() {
		return productId;
	}

	boolean isPreferred() {
		return preferred;
	}
}
