package com.stockpilot.catalog;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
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
import com.stockpilot.shared.validation.IsoCountry;

@RestController
class SupplierController {

	record SupplierRequest(
			@NotBlank(message = "Enter the supplier's name.") @Size(max = 120, message = "Use 120 characters or fewer.") String name,
			@Size(max = 100, message = "Use 100 characters or fewer.") String contactName,
			@Email(message = "Enter a valid email address.") @Size(max = 254) String email,
			@Size(max = 40, message = "Use 40 characters or fewer.") String phone,
			@Size(max = 200, message = "Use 200 characters or fewer.") String website,
			@Size(max = 200, message = "Use 200 characters or fewer.") String addressLine1,
			@Size(max = 100, message = "Use 100 characters or fewer.") String city,
			@IsoCountry String countryCode,
			@NotNull(message = "Enter a lead time in days.") @Min(value = 0, message = "Use 0 to 365 days.") @Max(value = 365, message = "Use 0 to 365 days.") Integer defaultLeadTimeDays,
			@Size(max = 2000, message = "Use 2000 characters or fewer.") String notes) {
	}

	record TermsRequest(
			@Size(max = 60, message = "Use 60 characters or fewer.") String supplierSku,
			@DecimalMin(value = "0", message = "The price can't be negative.") @Digits(integer = 15, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal unitPrice,
			@Min(value = 0, message = "Use 0 to 365 days.") @Max(value = 365, message = "Use 0 to 365 days.") Integer leadTimeDays,
			@NotNull(message = "Enter the minimum order.") @DecimalMin(value = "0", inclusive = false, message = "Use a quantity above 0.") @Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal minOrderQty,
			@NotNull(message = "Enter the order multiple.") @DecimalMin(value = "0", inclusive = false, message = "Use a quantity above 0.") @Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal orderMultiple,
			Boolean preferred) {
	}

	record SuppliedProduct(UUID productId, String sku, String name, Unit unit, boolean productArchived,
			String supplierSku, BigDecimal unitPrice, Integer leadTimeDays, int effectiveLeadTimeDays,
			BigDecimal minOrderQty, BigDecimal orderMultiple, boolean preferred) {
	}

	record SupplierSummary(UUID id, String name, String contactName, String email, String city, String countryCode,
			int defaultLeadTimeDays, long products, boolean archived) {
	}

	record SupplierView(UUID id, String name, String contactName, String email, String phone, String website,
			String addressLine1, String city, String countryCode, int defaultLeadTimeDays, String notes,
			boolean archived, boolean editable, List<SuppliedProduct> products) {
	}

	private final SupplierService suppliers;

	SupplierController(SupplierService suppliers) {
		this.suppliers = suppliers;
	}

	@GetMapping("/api/v1/suppliers")
	PageResponse<SupplierSummary> list(CurrentMember member, @RequestParam(defaultValue = "") String q,
			@RequestParam(defaultValue = "false") boolean archived, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size) {
		return suppliers.search(member, q, archived, page, size);
	}

	@PostMapping("/api/v1/suppliers")
	@ResponseStatus(HttpStatus.CREATED)
	SupplierView create(CurrentMember member, @Valid @RequestBody SupplierRequest body) {
		return suppliers.create(member, body);
	}

	@GetMapping("/api/v1/suppliers/{id}")
	SupplierView get(CurrentMember member, @PathVariable UUID id) {
		return suppliers.get(member, id);
	}

	@PutMapping("/api/v1/suppliers/{id}")
	SupplierView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody SupplierRequest body) {
		return suppliers.update(member, id, body);
	}

	@PostMapping("/api/v1/suppliers/{id}/archive")
	SupplierView archive(CurrentMember member, @PathVariable UUID id) {
		return suppliers.setArchived(member, id, true);
	}

	@PostMapping("/api/v1/suppliers/{id}/restore")
	SupplierView restore(CurrentMember member, @PathVariable UUID id) {
		return suppliers.setArchived(member, id, false);
	}

	/** Adds a product to what this supplier sells, or changes its terms. */
	@PutMapping("/api/v1/suppliers/{id}/products/{productId}")
	SupplierView saveTerms(CurrentMember member, @PathVariable UUID id, @PathVariable UUID productId,
			@Valid @RequestBody TermsRequest body) {
		return suppliers.saveTerms(member, id, productId, body);
	}

	@DeleteMapping("/api/v1/suppliers/{id}/products/{productId}")
	SupplierView removeTerms(CurrentMember member, @PathVariable UUID id, @PathVariable UUID productId) {
		return suppliers.removeTerms(member, id, productId);
	}
}
