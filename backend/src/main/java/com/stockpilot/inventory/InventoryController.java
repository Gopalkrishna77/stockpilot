package com.stockpilot.inventory;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.inventory.InventoryQueries.BalancePage;
import com.stockpilot.inventory.InventoryQueries.MovementView;
import com.stockpilot.inventory.InventoryQueries.ProductStock;
import com.stockpilot.inventory.InventoryQueries.ReservationView;
import com.stockpilot.inventory.InventoryQueries.TransferView;
import com.stockpilot.shared.PageResponse;

@RestController
class InventoryController {

	static final String KEY = "[A-Za-z0-9_-]{8,100}";

	static final String KEY_MESSAGE = "Reload the page and try again.";

	record MovementRequest(@NotNull(message = "Choose a product.") UUID productId,
			@NotNull(message = "Choose a warehouse.") UUID warehouseId, UUID locationId,
			@NotNull(message = "Enter a quantity.") @DecimalMin(value = "0", inclusive = false, message = "Use a quantity above 0.") @Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal quantity,
			@DecimalMin(value = "0", message = "The cost can't be negative.") @Digits(integer = 15, fraction = 4, message = "Use at most 4 decimal places.") BigDecimal unitCost,
			@Size(max = 60, message = "Use 60 characters or fewer.") String reference,
			@Size(max = 500, message = "Use 500 characters or fewer.") String note, UUID reservationId,
			@NotNull @Pattern(regexp = KEY, message = KEY_MESSAGE) String idempotencyKey) {
	}

	record AdjustmentRequest(@NotNull(message = "Choose a product.") UUID productId,
			@NotNull(message = "Choose a warehouse.") UUID warehouseId, UUID locationId,
			@Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal countedQuantity,
			@Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal change,
			@NotBlank(message = "Choose a reason.") @Pattern(regexp = "COUNT|DAMAGED|EXPIRED|LOST|FOUND|OTHER", message = "Choose a reason from the list.") String reason,
			@Size(max = 60, message = "Use 60 characters or fewer.") String reference,
			@Size(max = 500, message = "Use 500 characters or fewer.") String note,
			@NotNull @Pattern(regexp = KEY, message = KEY_MESSAGE) String idempotencyKey) {
	}

	record TransferRequest(@NotNull(message = "Choose a product.") UUID productId,
			@NotNull(message = "Choose where it comes from.") UUID fromWarehouseId,
			@NotNull(message = "Choose where it goes.") UUID toWarehouseId,
			@NotNull(message = "Enter a quantity.") @DecimalMin(value = "0", inclusive = false, message = "Use a quantity above 0.") @Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal quantity,
			@Size(max = 60, message = "Use 60 characters or fewer.") String reference,
			@Size(max = 500, message = "Use 500 characters or fewer.") String note,
			@NotNull @Pattern(regexp = KEY, message = KEY_MESSAGE) String idempotencyKey) {
	}

	record ReservationRequest(@NotNull(message = "Choose a product.") UUID productId,
			@NotNull(message = "Choose a warehouse.") UUID warehouseId,
			@NotNull(message = "Enter a quantity.") @DecimalMin(value = "0", inclusive = false, message = "Use a quantity above 0.") @Digits(integer = 12, fraction = 3, message = "Use at most 3 decimal places.") BigDecimal quantity,
			@NotBlank(message = "Enter the order it is for.") @Size(max = 60, message = "Use 60 characters or fewer.") String reference,
			@Size(max = 500, message = "Use 500 characters or fewer.") String note,
			@NotNull @Pattern(regexp = KEY, message = KEY_MESSAGE) String idempotencyKey) {
	}

	record ReverseRequest(@Size(max = 500, message = "Use 500 characters or fewer.") String note) {
	}

	record Created(UUID id) {
	}

	private final InventoryService inventory;
	private final InventoryQueries queries;
	private final LedgerCheck check;

	InventoryController(InventoryService inventory, InventoryQueries queries, LedgerCheck check) {
		this.inventory = inventory;
		this.queries = queries;
		this.check = check;
	}

	// ---- Reading ----

	@GetMapping("/api/v1/inventory/balances")
	BalancePage balances(CurrentMember member, @RequestParam(defaultValue = "") String q,
			@RequestParam(required = false) UUID warehouse, @RequestParam(required = false) UUID category,
			@RequestParam(defaultValue = "false") boolean outOfStock, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size) {
		return queries.balances(member, q, warehouse, category, outOfStock, page, size);
	}

	@GetMapping("/api/v1/inventory/products/{productId}")
	ProductStock productStock(CurrentMember member, @PathVariable UUID productId) {
		return queries.productStock(member, productId);
	}

	@GetMapping("/api/v1/inventory/movements")
	PageResponse<MovementView> movements(CurrentMember member, @RequestParam(required = false) UUID product,
			@RequestParam(required = false) UUID warehouse, @RequestParam(required = false) String type,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
		return queries.movements(member, product, warehouse, type, page, size);
	}

	@GetMapping("/api/v1/inventory/transfers")
	List<TransferView> transfers(CurrentMember member, @RequestParam(defaultValue = "IN_TRANSIT") String status) {
		return queries.transfers(member, status);
	}

	@GetMapping("/api/v1/inventory/reservations")
	List<ReservationView> reservations(CurrentMember member, @RequestParam(defaultValue = "OPEN") String status,
			@RequestParam(required = false) UUID product) {
		return queries.reservations(member, status, product);
	}

	/** Compares every balance with the sum of its movements. An empty list means all is well. */
	@GetMapping("/api/v1/inventory/check")
	List<LedgerCheck.Mismatch> check(CurrentMember member) {
		return check.forOrganization(member.organizationId());
	}

	// ---- Changing stock ----

	@PostMapping("/api/v1/inventory/receipts")
	@ResponseStatus(HttpStatus.CREATED)
	MovementView receive(CurrentMember member, @Valid @RequestBody MovementRequest body) {
		return queries.movement(member, inventory.receive(member, body));
	}

	@PostMapping("/api/v1/inventory/shipments")
	@ResponseStatus(HttpStatus.CREATED)
	MovementView ship(CurrentMember member, @Valid @RequestBody MovementRequest body) {
		return queries.movement(member, inventory.ship(member, body));
	}

	@PostMapping("/api/v1/inventory/returns")
	@ResponseStatus(HttpStatus.CREATED)
	MovementView customerReturn(CurrentMember member, @Valid @RequestBody MovementRequest body) {
		return queries.movement(member, inventory.customerReturn(member, body));
	}

	@PostMapping("/api/v1/inventory/adjustments")
	@ResponseStatus(HttpStatus.CREATED)
	MovementView adjust(CurrentMember member, @Valid @RequestBody AdjustmentRequest body) {
		return queries.movement(member, inventory.adjust(member, body));
	}

	@PostMapping("/api/v1/inventory/movements/{id}/reverse")
	@ResponseStatus(HttpStatus.CREATED)
	MovementView reverse(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ReverseRequest body) {
		return queries.movement(member, inventory.reverse(member, id, body.note()));
	}

	@PostMapping("/api/v1/inventory/transfers")
	@ResponseStatus(HttpStatus.CREATED)
	Created startTransfer(CurrentMember member, @Valid @RequestBody TransferRequest body) {
		return new Created(inventory.startTransfer(member, body));
	}

	@PostMapping("/api/v1/inventory/transfers/{id}/receive")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void receiveTransfer(CurrentMember member, @PathVariable UUID id) {
		inventory.receiveTransfer(member, id);
	}

	@PostMapping("/api/v1/inventory/transfers/{id}/cancel")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void cancelTransfer(CurrentMember member, @PathVariable UUID id) {
		inventory.cancelTransfer(member, id);
	}

	@PostMapping("/api/v1/inventory/reservations")
	@ResponseStatus(HttpStatus.CREATED)
	Created reserve(CurrentMember member, @Valid @RequestBody ReservationRequest body) {
		return new Created(inventory.reserve(member, body));
	}

	@PostMapping("/api/v1/inventory/reservations/{id}/cancel")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void cancelReservation(CurrentMember member, @PathVariable UUID id) {
		inventory.cancelReservation(member, id);
	}
}
