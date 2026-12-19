package com.stockpilot.warehouse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.Changes;
import com.stockpilot.shared.Text;
import com.stockpilot.shared.validation.IsoCountry;

/** Warehouses and their bin locations. Everyone can read them; EDIT_CATALOG changes them. */
@RestController
class WarehouseController {

	static final UUID NO_ID = new UUID(0, 0);

	record WarehouseRequest(
			@NotBlank(message = "Enter a short code.") @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9-]{0,9}", message = "Use up to 10 letters, digits or -.") String code,
			@NotBlank(message = "Enter the warehouse's name.") @Size(max = 100, message = "Use 100 characters or fewer.") String name,
			@Size(max = 200, message = "Use 200 characters or fewer.") String addressLine1,
			@Size(max = 100, message = "Use 100 characters or fewer.") String city,
			@Size(max = 100, message = "Use 100 characters or fewer.") String region,
			@Size(max = 20, message = "Use 20 characters or fewer.") String postalCode,
			@IsoCountry String countryCode, Boolean allowNegativeStock) {
	}

	record LocationRequest(
			@NotBlank(message = "Enter a code, such as A-01-03.") @Pattern(regexp = "[A-Za-z0-9][A-Za-z0-9./-]{0,19}", message = "Use up to 20 letters, digits, . / or -.") String code,
			@Size(max = 100, message = "Use 100 characters or fewer.") String description, Boolean archived) {
	}

	record LocationView(UUID id, String code, String description, boolean archived) {
	}

	record WarehouseSummary(UUID id, String code, String name, String city, String countryCode,
			boolean allowNegativeStock, long locations, boolean archived) {
	}

	record WarehouseView(UUID id, String code, String name, String addressLine1, String city, String region,
			String postalCode, String countryCode, boolean allowNegativeStock, boolean archived, boolean editable,
			List<LocationView> locations) {
	}

	private final Warehouses service;

	WarehouseController(Warehouses service) {
		this.service = service;
	}

	@GetMapping("/api/v1/warehouses")
	List<WarehouseSummary> list(CurrentMember member) {
		return service.list(member);
	}

	@PostMapping("/api/v1/warehouses")
	@ResponseStatus(HttpStatus.CREATED)
	WarehouseView create(CurrentMember member, @Valid @RequestBody WarehouseRequest body) {
		return service.create(member, body);
	}

	@GetMapping("/api/v1/warehouses/{id}")
	WarehouseView get(CurrentMember member, @PathVariable UUID id) {
		return service.get(member, id);
	}

	@PutMapping("/api/v1/warehouses/{id}")
	WarehouseView update(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody WarehouseRequest body) {
		return service.update(member, id, body);
	}

	@PostMapping("/api/v1/warehouses/{id}/archive")
	WarehouseView archive(CurrentMember member, @PathVariable UUID id) {
		return service.setArchived(member, id, true);
	}

	@PostMapping("/api/v1/warehouses/{id}/restore")
	WarehouseView restore(CurrentMember member, @PathVariable UUID id) {
		return service.setArchived(member, id, false);
	}

	@PostMapping("/api/v1/warehouses/{id}/locations")
	@ResponseStatus(HttpStatus.CREATED)
	WarehouseView addLocation(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody LocationRequest body) {
		return service.saveLocation(member, id, null, body);
	}

	@PutMapping("/api/v1/warehouses/{id}/locations/{locationId}")
	WarehouseView updateLocation(CurrentMember member, @PathVariable UUID id, @PathVariable UUID locationId,
			@Valid @RequestBody LocationRequest body) {
		return service.saveLocation(member, id, locationId, body);
	}

	/** The rules behind the endpoints above, also used to set up demo sandboxes. */
	@Service
	public static class Warehouses {

		private final WarehouseRepository warehouses;
		private final LocationRepository locations;
		private final AuditLog audit;

		Warehouses(WarehouseRepository warehouses, LocationRepository locations, AuditLog audit) {
			this.warehouses = warehouses;
			this.locations = locations;
			this.audit = audit;
		}

		@Transactional(readOnly = true)
		List<WarehouseSummary> list(CurrentMember member) {
			return warehouses.findAllInOrganization(member.organizationId()).stream().map(w -> {
				Warehouse.Details d = w.details();
				long bins = locations.findByWarehouseIdOrderByCodeAsc(w.getId()).stream().filter(l -> !l.isArchived()).count();
				return new WarehouseSummary(w.getId(), d.code(), d.name(), d.city(), d.countryCode(),
						d.allowNegativeStock(), bins, w.isArchived());
			}).toList();
		}

		@Transactional(readOnly = true)
		WarehouseView get(CurrentMember member, UUID id) {
			return view(member, find(member, id));
		}

		@Transactional
		WarehouseView create(CurrentMember member, WarehouseRequest body) {
			member.require(Permission.EDIT_CATALOG);
			Warehouse warehouse = new Warehouse(member.organizationId());
			warehouse.update(details(member, body, NO_ID));
			warehouses.saveAndFlush(warehouse);
			audit.record(member.organizationId(), member.userId(), "warehouse.created", "warehouse", warehouse.getId(),
					Map.of("code", warehouse.getCode(), "name", warehouse.getName()));
			return view(member, warehouse);
		}

		@Transactional
		WarehouseView update(CurrentMember member, UUID id, WarehouseRequest body) {
			member.require(Permission.EDIT_CATALOG);
			Warehouse warehouse = find(member, id);
			Warehouse.Details after = details(member, body, id);
			List<String> changed = Changes.between(warehouse.details(), after);
			if (!changed.isEmpty()) {
				warehouse.update(after);
				warehouses.saveAndFlush(warehouse);
				Map<String, Object> details = new LinkedHashMap<>();
				details.put("code", after.code());
				details.put("fields", changed);
				audit.record(member.organizationId(), member.userId(), "warehouse.updated", "warehouse", id, details);
			}
			return view(member, warehouse);
		}

		@Transactional
		WarehouseView setArchived(CurrentMember member, UUID id, boolean archived) {
			member.require(Permission.EDIT_CATALOG);
			Warehouse warehouse = find(member, id);
			if (warehouse.isArchived() != archived) {
				warehouse.setArchived(archived);
				audit.record(member.organizationId(), member.userId(),
						archived ? "warehouse.archived" : "warehouse.restored", "warehouse", id,
						Map.of("code", warehouse.getCode(), "name", warehouse.getName()));
			}
			return view(member, warehouse);
		}

		/** Adds a location when {@code locationId} is null, otherwise changes or archives it. */
		@Transactional
		public WarehouseView saveLocation(CurrentMember member, UUID warehouseId, UUID locationId,
				LocationRequest body) {
			member.require(Permission.EDIT_CATALOG);
			Warehouse warehouse = find(member, warehouseId);
			String code = body.code().strip().toUpperCase(Locale.ROOT);
			Location location = locationId == null ? new Location(member.organizationId(), warehouseId)
					: locations.findByIdAndWarehouseIdAndOrganizationId(locationId, warehouseId, member.organizationId())
						.orElseThrow(() -> ApiException.notFound("Location"));
			if (locations.codeTaken(warehouseId, code, locationId == null ? NO_ID : locationId)) {
				throw ApiException.field(HttpStatus.CONFLICT, "location_exists", "code",
						"This warehouse already has a location with this code.");
			}
			boolean archive = Boolean.TRUE.equals(body.archived());
			String action = locationId == null ? "location.added"
					: archive != location.isArchived() ? (archive ? "location.archived" : "location.restored")
							: "location.updated";
			location.update(code, Text.clean(body.description()));
			location.setArchived(archive);
			locations.saveAndFlush(location);
			audit.record(member.organizationId(), member.userId(), action, "warehouse", warehouseId,
					Map.of("warehouse", warehouse.getCode(), "location", code));
			return view(member, warehouse);
		}

		Warehouse find(CurrentMember member, UUID id) {
			return warehouses.findByIdAndOrganizationId(id, member.organizationId())
				.orElseThrow(() -> ApiException.notFound("Warehouse"));
		}

		private Warehouse.Details details(CurrentMember member, WarehouseRequest b, UUID except) {
			String code = b.code().strip().toUpperCase(Locale.ROOT);
			if (warehouses.codeTaken(member.organizationId(), code, except)) {
				throw ApiException.field(HttpStatus.CONFLICT, "warehouse_exists", "code",
						"Another warehouse already uses this code.");
			}
			return new Warehouse.Details(code, b.name().strip(), Text.clean(b.addressLine1()), Text.clean(b.city()),
					Text.clean(b.region()), Text.clean(b.postalCode()), Text.clean(b.countryCode()),
					Boolean.TRUE.equals(b.allowNegativeStock()));
		}

		private WarehouseView view(CurrentMember member, Warehouse w) {
			Warehouse.Details d = w.details();
			return new WarehouseView(w.getId(), d.code(), d.name(), d.addressLine1(), d.city(), d.region(),
					d.postalCode(), d.countryCode(), d.allowNegativeStock(), w.isArchived(),
					member.can(Permission.EDIT_CATALOG),
					locations.findByWarehouseIdOrderByCodeAsc(w.getId())
						.stream()
						.map(l -> new LocationView(l.getId(), l.getCode(), l.getDescription(), l.isArchived()))
						.toList());
		}
	}
}
