package com.stockpilot.catalog;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.stockpilot.identity.CurrentMember;

/** Adds the categories, products, suppliers and terms of a demo sandbox, through the normal rules. */
@Component
public class DemoCatalog {

	private final CategoryController categories;
	private final ProductService products;
	private final SupplierService suppliers;

	DemoCatalog(CategoryController categories, ProductService products, SupplierService suppliers) {
		this.categories = categories;
		this.products = products;
		this.suppliers = suppliers;
	}

	public UUID category(CurrentMember member, String name) {
		return categories.create(member, new CategoryController.CategoryRequest(name)).id();
	}

	public UUID product(CurrentMember member, String sku, String name, UUID categoryId, String unit, String barcode,
			BigDecimal unitCost) {
		return products.create(member,
				new ProductController.ProductRequest(sku, name, categoryId, unit, barcode, unitCost, null, null))
			.id();
	}

	public UUID supplier(CurrentMember member, String name, String contactName, String email, String phone,
			String city, String countryCode, int leadTimeDays) {
		return suppliers.create(member, new SupplierController.SupplierRequest(name, contactName, email, phone, null,
				null, city, countryCode, leadTimeDays, null)).id();
	}

	public void terms(CurrentMember member, UUID supplierId, UUID productId, String supplierSku, BigDecimal unitPrice,
			Integer leadTimeDays, BigDecimal minOrderQty, BigDecimal orderMultiple, boolean preferred) {
		suppliers.saveTerms(member, supplierId, productId, new SupplierController.TermsRequest(supplierSku, unitPrice,
				leadTimeDays, minOrderQty, orderMultiple, preferred));
	}
}
