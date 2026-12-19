package com.stockpilot.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.shared.PageResponse;

@RestController
class ProductController {

	record ProductRequest(
			@NotBlank(message = "Enter a SKU.") @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9._/-]{0,39}", message = "Use up to 40 letters, digits, . _ / or -, starting with a letter or digit.") String sku,
			@NotBlank(message = "Enter the product's name.") @Size(max = 200, message = "Use 200 characters or fewer.") String name,
			UUID categoryId,
			@NotBlank(message = "Choose a unit.") String unit,
			@Pattern(regexp = "([0-9]{8}|[0-9]{12,14})?", message = "Use 8, 12, 13 or 14 digits.") String barcode,
			@DecimalMin(value = "0", message = "The cost can't be negative.") @Digits(integer = 15, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal unitCost,
			@Size(max = 2000, message = "Use 2000 characters or fewer.") String description,
			/** The version the editor started from; a newer saved version means someone else changed it. */
			Long version) {
	}

	record CategoryRef(UUID id, String name) {
	}

	record SupplierTerms(UUID supplierId, String supplierName, String supplierSku, BigDecimal unitPrice,
			Integer leadTimeDays, int effectiveLeadTimeDays, BigDecimal minOrderQty, BigDecimal orderMultiple,
			boolean preferred) {
	}

	record ProductSummary(UUID id, String sku, String name, CategoryRef category, Unit unit, String barcode,
			BigDecimal unitCost, String preferredSupplier, boolean archived) {
	}

	record ProductView(UUID id, String sku, String name, CategoryRef category, Unit unit, String barcode,
			BigDecimal unitCost, String description, boolean archived, long version, boolean editable,
			List<SupplierTerms> suppliers, Instant createdAt, Instant updatedAt) {
	}

	private final ProductService products;

	ProductController(ProductService products) {
		this.products = products;
	}

	@GetMapping("/api/v1/products")
	PageResponse<ProductSummary> list(CurrentMember member, @RequestParam(defaultValue = "") String q,
			@RequestParam(required = false) UUID category, @RequestParam(defaultValue = "false") boolean archived,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
		return products.search(member, q, category, archived, page, size);
	}

	@PostMapping("/api/v1/products")
	@ResponseStatus(HttpStatus.CREATED)
	ProductView create(CurrentMember member, @Valid @RequestBody ProductRequest body) {
		return products.create(member, body);
	}

	@GetMapping("/api/v1/products/{id}")
	ProductView get(CurrentMember member, @PathVariable UUID id) {
		return products.get(member, id);
	}

	@PutMapping("/api/v1/products/{id}")
	ProductView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ProductRequest body) {
		return products.update(member, id, body);
	}

	@PostMapping("/api/v1/products/{id}/archive")
	ProductView archive(CurrentMember member, @PathVariable UUID id) {
		return products.setArchived(member, id, true);
	}

	@PostMapping("/api/v1/products/{id}/restore")
	ProductView restore(CurrentMember member, @PathVariable UUID id) {
		return products.setArchived(member, id, false);
	}
}
