package com.stockpilot.catalog;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.catalog.SupplierController.SuppliedProduct;
import com.stockpilot.catalog.SupplierController.SupplierRequest;
import com.stockpilot.catalog.SupplierController.SupplierSummary;
import com.stockpilot.catalog.SupplierController.SupplierView;
import com.stockpilot.catalog.SupplierController.TermsRequest;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.Changes;
import com.stockpilot.shared.PageResponse;
import com.stockpilot.shared.Text;

/** Suppliers and the terms they sell each product on. EDIT_SUPPLIERS changes them. */
@Service
class SupplierService {

	private final SupplierRepository suppliers;
	private final SupplierProductRepository terms;
	private final ProductRepository products;
	private final JdbcClient jdbc;
	private final AuditLog audit;
	private final EntityManager entityManager;

	SupplierService(SupplierRepository suppliers, SupplierProductRepository terms, ProductRepository products,
			JdbcClient jdbc, AuditLog audit, EntityManager entityManager) {
		this.suppliers = suppliers;
		this.terms = terms;
		this.products = products;
		this.jdbc = jdbc;
		this.audit = audit;
		this.entityManager = entityManager;
	}

	@Transactional(readOnly = true)
	PageResponse<SupplierSummary> search(CurrentMember member, String query, boolean archived, int page, int size) {
		var result = suppliers.search(member.organizationId(), archived, Text.likePattern(query),
				PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100), Sort.by(Sort.Order.asc("name").ignoreCase())));
		Map<UUID, Long> counts = productCounts(member.organizationId(),
				result.getContent().stream().map(Supplier::getId).toList());
		return PageResponse.of(result, s -> {
			Supplier.Details d = s.details();
			return new SupplierSummary(s.getId(), d.name(), d.contactName(), d.email(), d.city(), d.countryCode(),
					d.defaultLeadTimeDays(), counts.getOrDefault(s.getId(), 0L), s.isArchived());
		});
	}

	@Transactional(readOnly = true)
	SupplierView get(CurrentMember member, UUID id) {
		return view(member, find(member, id));
	}

	@Transactional
	SupplierView create(CurrentMember member, SupplierRequest body) {
		member.require(Permission.EDIT_SUPPLIERS);
		Supplier supplier = new Supplier(member.organizationId());
		supplier.update(details(member, body, CategoryController.NO_ID));
		suppliers.saveAndFlush(supplier);
		audit.record(member.organizationId(), member.userId(), "supplier.created", "supplier", supplier.getId(),
				Map.of("name", supplier.getName()));
		return view(member, supplier);
	}

	@Transactional
	SupplierView update(CurrentMember member, UUID id, SupplierRequest body) {
		member.require(Permission.EDIT_SUPPLIERS);
		Supplier supplier = find(member, id);
		Supplier.Details after = details(member, body, id);
		List<String> changed = Changes.between(supplier.details(), after);
		if (!changed.isEmpty()) {
			supplier.update(after);
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("name", after.name());
			details.put("fields", changed);
			audit.record(member.organizationId(), member.userId(), "supplier.updated", "supplier", id, details);
		}
		return view(member, supplier);
	}

	@Transactional
	SupplierView setArchived(CurrentMember member, UUID id, boolean archived) {
		member.require(Permission.EDIT_SUPPLIERS);
		Supplier supplier = find(member, id);
		if (supplier.isArchived() != archived) {
			supplier.setArchived(archived);
			audit.record(member.organizationId(), member.userId(),
					archived ? "supplier.archived" : "supplier.restored", "supplier", id,
					Map.of("name", supplier.getName()));
		}
		return view(member, supplier);
	}

	@Transactional
	SupplierView saveTerms(CurrentMember member, UUID supplierId, UUID productId, TermsRequest body) {
		member.require(Permission.EDIT_SUPPLIERS);
		Supplier supplier = find(member, supplierId);
		Product product = products.findByIdAndOrganizationId(productId, member.organizationId())
			.orElseThrow(() -> ApiException.notFound("Product"));
		checkQuantity(product, body.minOrderQty(), "minOrderQty");
		checkQuantity(product, body.orderMultiple(), "orderMultiple");

		SupplierProduct.Terms after = new SupplierProduct.Terms(Text.clean(body.supplierSku()),
				body.unitPrice() == null ? null : body.unitPrice().setScale(4), body.leadTimeDays(),
				body.minOrderQty().setScale(3), body.orderMultiple().setScale(3), Boolean.TRUE.equals(body.preferred()));
		SupplierProduct row = terms.findBySupplierIdAndProductId(supplierId, productId).orElse(null);
		boolean added = row == null;
		if (added) {
			row = new SupplierProduct(member.organizationId(), supplierId, productId);
		}
		else if (Changes.between(row.terms(), after).isEmpty()) {
			return view(member, supplier);
		}
		// Only one preferred supplier per product: this one takes over.
		if (after.preferred()) {
			for (SupplierProduct other : terms.findByOrganizationIdAndProductIdAndPreferredTrue(member.organizationId(),
					productId)) {
				if (other != row) {
					other.notPreferred();
				}
			}
			entityManager.flush();
		}
		row.update(after);
		terms.saveAndFlush(row);

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("supplier", supplier.getName());
		details.put("sku", product.getSku());
		details.put("preferred", after.preferred());
		audit.record(member.organizationId(), member.userId(), added ? "supplier_product.added" : "supplier_product.updated",
				"supplier", supplierId, details);
		return view(member, supplier);
	}

	@Transactional
	SupplierView removeTerms(CurrentMember member, UUID supplierId, UUID productId) {
		member.require(Permission.EDIT_SUPPLIERS);
		Supplier supplier = find(member, supplierId);
		SupplierProduct row = terms.findBySupplierIdAndProductId(supplierId, productId)
			.orElseThrow(() -> ApiException.notFound("Product"));
		String sku = products.findById(productId).map(Product::getSku).orElse("");
		terms.delete(row);
		audit.record(member.organizationId(), member.userId(), "supplier_product.removed", "supplier", supplierId,
				Map.of("supplier", supplier.getName(), "sku", sku));
		return view(member, supplier);
	}

	Supplier find(CurrentMember member, UUID id) {
		return suppliers.findByIdAndOrganizationId(id, member.organizationId())
			.orElseThrow(() -> ApiException.notFound("Supplier"));
	}

	/** Order quantities follow the product's unit: whole numbers unless it is weighed or measured. */
	private static void checkQuantity(Product product, BigDecimal quantity, String field) {
		if (!product.getUnit().fits(quantity)) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "too_many_decimals", field,
					product.getUnit().decimals() == 0 ? "Use a whole number for this product."
							: "Use at most " + product.getUnit().decimals() + " decimal places.");
		}
	}

	private Supplier.Details details(CurrentMember member, SupplierRequest b, UUID except) {
		String name = b.name().strip();
		if (suppliers.nameTaken(member.organizationId(), name, except)) {
			throw ApiException.field(HttpStatus.CONFLICT, "supplier_exists", "name",
					"There is already a supplier with this name.");
		}
		return new Supplier.Details(name, Text.clean(b.contactName()), Text.clean(b.email()), Text.clean(b.phone()),
				Text.clean(b.website()), Text.clean(b.addressLine1()), Text.clean(b.city()), Text.clean(b.countryCode()),
				b.defaultLeadTimeDays(), Text.clean(b.notes()));
	}

	private SupplierView view(CurrentMember member, Supplier s) {
		Supplier.Details d = s.details();
		List<SuppliedProduct> supplied = jdbc.sql("""
				SELECT p.id, p.sku, p.name, p.unit, p.archived_at IS NOT NULL AS archived, sp.supplier_sku,
				       sp.unit_price, sp.lead_time_days, sp.min_order_qty, sp.order_multiple, sp.preferred
				FROM supplier_product sp JOIN product p ON p.id = sp.product_id
				WHERE sp.organization_id = :org AND sp.supplier_id = :supplier
				ORDER BY lower(p.sku)
				""")
			.param("org", member.organizationId())
			.param("supplier", s.getId())
			.query((rs, n) -> {
				Integer lead = (Integer) rs.getObject("lead_time_days");
				return new SuppliedProduct(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("name"),
						Unit.valueOf(rs.getString("unit")), rs.getBoolean("archived"), rs.getString("supplier_sku"),
						rs.getBigDecimal("unit_price"), lead, lead == null ? d.defaultLeadTimeDays() : lead,
						rs.getBigDecimal("min_order_qty"), rs.getBigDecimal("order_multiple"),
						rs.getBoolean("preferred"));
			})
			.list();
		return new SupplierView(s.getId(), d.name(), d.contactName(), d.email(), d.phone(), d.website(),
				d.addressLine1(), d.city(), d.countryCode(), d.defaultLeadTimeDays(), d.notes(), s.isArchived(),
				member.can(Permission.EDIT_SUPPLIERS), supplied);
	}

	private Map<UUID, Long> productCounts(UUID organizationId, List<UUID> supplierIds) {
		Map<UUID, Long> counts = new LinkedHashMap<>();
		if (supplierIds.isEmpty()) {
			return counts;
		}
		jdbc.sql("""
				SELECT supplier_id, count(*) FROM supplier_product
				WHERE organization_id = :org AND supplier_id IN (:ids) GROUP BY supplier_id
				""")
			.param("org", organizationId)
			.param("ids", supplierIds)
			.query((rs, n) -> counts.put(rs.getObject(1, UUID.class), rs.getLong(2)))
			.list();
		return counts;
	}
}
