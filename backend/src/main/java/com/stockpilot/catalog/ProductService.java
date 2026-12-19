package com.stockpilot.catalog;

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

import com.stockpilot.audit.AuditLog;
import com.stockpilot.catalog.ProductController.CategoryRef;
import com.stockpilot.catalog.ProductController.ProductRequest;
import com.stockpilot.catalog.ProductController.ProductSummary;
import com.stockpilot.catalog.ProductController.ProductView;
import com.stockpilot.catalog.ProductController.SupplierTerms;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.Changes;
import com.stockpilot.shared.PageResponse;
import com.stockpilot.shared.Text;

/** The product catalogue. Everyone in the organisation can read it; EDIT_CATALOG changes it. */
@Service
class ProductService {

	private final ProductRepository products;
	private final CategoryRepository categories;
	private final JdbcClient jdbc;
	private final AuditLog audit;

	ProductService(ProductRepository products, CategoryRepository categories, JdbcClient jdbc, AuditLog audit) {
		this.products = products;
		this.categories = categories;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@Transactional(readOnly = true)
	PageResponse<ProductSummary> search(CurrentMember member, String query, UUID categoryId, boolean archived,
			int page, int size) {
		var result = products.search(member.organizationId(), archived, categoryId != null,
				categoryId == null ? CategoryController.NO_ID : categoryId, Text.likePattern(query),
				PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100), Sort.by(Sort.Order.asc("sku").ignoreCase())));
		Map<UUID, String> names = categoryNames(member.organizationId());
		Map<UUID, String> preferred = preferredSuppliers(member.organizationId(),
				result.getContent().stream().map(Product::getId).toList());
		return PageResponse.of(result, p -> {
			Product.Details d = p.details();
			return new ProductSummary(p.getId(), d.sku(), d.name(), category(d.categoryId(), names), d.unit(),
					d.barcode(), d.unitCost(), preferred.get(p.getId()), p.isArchived());
		});
	}

	@Transactional(readOnly = true)
	ProductView get(CurrentMember member, UUID id) {
		return view(member, find(member, id));
	}

	@Transactional
	ProductView create(CurrentMember member, ProductRequest body) {
		member.require(Permission.EDIT_CATALOG);
		Product product = new Product(member.organizationId());
		product.update(details(member, body, CategoryController.NO_ID));
		products.saveAndFlush(product);
		audit.record(member.organizationId(), member.userId(), "product.created", "product", product.getId(),
				Map.of("sku", product.getSku(), "name", product.getName()));
		return view(member, product);
	}

	@Transactional
	ProductView update(CurrentMember member, UUID id, ProductRequest body) {
		member.require(Permission.EDIT_CATALOG);
		Product product = find(member, id);
		if (body.version() != null && body.version() != product.getVersion()) {
			throw ApiException.conflict("edited_elsewhere",
					"Someone else changed this product while you were editing. Reload it to see their changes.");
		}
		Product.Details after = details(member, body, id);
		List<String> changed = Changes.between(product.details(), after);
		if (!changed.isEmpty()) {
			product.update(after);
			products.saveAndFlush(product);
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("sku", after.sku());
			details.put("fields", changed);
			audit.record(member.organizationId(), member.userId(), "product.updated", "product", id, details);
		}
		return view(member, product);
	}

	@Transactional
	ProductView setArchived(CurrentMember member, UUID id, boolean archived) {
		member.require(Permission.EDIT_CATALOG);
		Product product = find(member, id);
		if (product.isArchived() != archived) {
			product.setArchived(archived);
			products.saveAndFlush(product);
			audit.record(member.organizationId(), member.userId(), archived ? "product.archived" : "product.restored",
					"product", id, Map.of("sku", product.getSku(), "name", product.getName()));
		}
		return view(member, product);
	}

	Product find(CurrentMember member, UUID id) {
		return products.findByIdAndOrganizationId(id, member.organizationId())
			.orElseThrow(() -> ApiException.notFound("Product"));
	}

	private Product.Details details(CurrentMember member, ProductRequest b, UUID except) {
		String sku = b.sku().strip();
		if (products.skuTaken(member.organizationId(), sku, except)) {
			throw ApiException.field(HttpStatus.CONFLICT, "sku_taken", "sku", "Another product already has this SKU.");
		}
		String barcode = Text.clean(b.barcode());
		if (barcode != null && products.barcodeTaken(member.organizationId(), barcode, except)) {
			throw ApiException.field(HttpStatus.CONFLICT, "barcode_taken", "barcode",
					"Another product already has this barcode.");
		}
		Unit unit = Unit.parse(b.unit());
		if (unit == null) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_unit", "unit", "Choose a unit from the list.");
		}
		if (b.categoryId() != null && categories.findByIdAndOrganizationId(b.categoryId(), member.organizationId())
			.isEmpty()) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_category", "categoryId",
					"Choose a category from the list.");
		}
		return new Product.Details(sku, b.name().strip(), b.categoryId(), unit, barcode,
				b.unitCost() == null ? null : b.unitCost().setScale(4), Text.clean(b.description()));
	}

	private ProductView view(CurrentMember member, Product p) {
		Product.Details d = p.details();
		return new ProductView(p.getId(), d.sku(), d.name(),
				category(d.categoryId(), categoryNames(member.organizationId())), d.unit(), d.barcode(),
				d.unitCost(), d.description(), p.isArchived(), p.getVersion(),
				member.can(Permission.EDIT_CATALOG), supplierTerms(member.organizationId(), p.getId()),
				p.getCreatedAt(), p.getUpdatedAt());
	}

	private List<SupplierTerms> supplierTerms(UUID organizationId, UUID productId) {
		return jdbc.sql("""
				SELECT s.id, s.name, sp.supplier_sku, sp.unit_price, sp.lead_time_days, s.default_lead_time_days,
				       sp.min_order_qty, sp.order_multiple, sp.preferred
				FROM supplier_product sp JOIN supplier s ON s.id = sp.supplier_id
				WHERE sp.organization_id = :org AND sp.product_id = :product
				ORDER BY sp.preferred DESC, lower(s.name)
				""")
			.param("org", organizationId)
			.param("product", productId)
			.query((rs, n) -> {
				Integer lead = (Integer) rs.getObject("lead_time_days");
				return new SupplierTerms(rs.getObject("id", UUID.class), rs.getString("name"),
						rs.getString("supplier_sku"), rs.getBigDecimal("unit_price"), lead,
						lead == null ? rs.getInt("default_lead_time_days") : lead, rs.getBigDecimal("min_order_qty"),
						rs.getBigDecimal("order_multiple"), rs.getBoolean("preferred"));
			})
			.list();
	}

	private Map<UUID, String> categoryNames(UUID organizationId) {
		Map<UUID, String> names = new LinkedHashMap<>();
		categories.findByOrganizationIdOrderByNameAsc(organizationId).forEach(c -> names.put(c.getId(), c.getName()));
		return names;
	}

	private Map<UUID, String> preferredSuppliers(UUID organizationId, List<UUID> productIds) {
		Map<UUID, String> names = new LinkedHashMap<>();
		if (productIds.isEmpty()) {
			return names;
		}
		jdbc.sql("""
				SELECT sp.product_id, s.name FROM supplier_product sp JOIN supplier s ON s.id = sp.supplier_id
				WHERE sp.organization_id = :org AND sp.preferred AND sp.product_id IN (:ids)
				""")
			.param("org", organizationId)
			.param("ids", productIds)
			.query((rs, n) -> names.put(rs.getObject(1, UUID.class), rs.getString(2)))
			.list();
		return names;
	}

	private static CategoryRef category(UUID id, Map<UUID, String> names) {
		return id == null ? null : new CategoryRef(id, names.getOrDefault(id, "Unknown"));
	}
}
