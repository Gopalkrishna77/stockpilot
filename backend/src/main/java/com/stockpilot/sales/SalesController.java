package com.stockpilot.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.CurrentMember;

/** Sales history, as imported. It is demand data for forecasting; it does not move stock. */
@RestController
class SalesController {

	record SaleView(UUID id, LocalDate soldOn, UUID productId, String sku, String productName, String unit,
			String warehouseCode, BigDecimal quantity, BigDecimal returned, String channel, String source,
			String reference, UUID importId, String importFile) {
	}

	record SalesPage(List<SaleView> items, int page, int size, long totalItems, int totalPages, BigDecimal quantity,
			BigDecimal returned, LocalDate firstDay, LocalDate lastDay) {
	}

	private final JdbcClient jdbc;

	SalesController(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@GetMapping("/api/v1/sales")
	SalesPage list(CurrentMember member, @RequestParam(required = false) UUID product,
			@RequestParam(required = false) UUID warehouse,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
		int limit = Math.clamp(size, 1, 200);
		String where = """
				FROM sales_transaction s
				WHERE s.organization_id = :org
				  AND (CAST(:product AS uuid) IS NULL OR s.product_id = :product)
				  AND (CAST(:warehouse AS uuid) IS NULL OR s.warehouse_id = :warehouse)
				  AND (CAST(:from AS date) IS NULL OR s.sold_on >= :from)
				  AND (CAST(:to AS date) IS NULL OR s.sold_on <= :to)
				""";
		var totals = jdbc.sql("""
				SELECT count(*), coalesce(sum(s.quantity), 0), coalesce(sum(s.returned), 0), min(s.sold_on), max(s.sold_on)
				""" + where)
			.param("org", member.organizationId())
			.param("product", product)
			.param("warehouse", warehouse)
			.param("from", from)
			.param("to", to)
			.query((rs, n) -> new Object[] { rs.getLong(1), rs.getBigDecimal(2), rs.getBigDecimal(3),
					rs.getObject(4, LocalDate.class), rs.getObject(5, LocalDate.class) })
			.single();
		long total = (Long) totals[0];
		List<SaleView> items = jdbc.sql("""
				SELECT s.id, s.sold_on, s.product_id, p.sku, p.name, p.unit, w.code, s.quantity, s.returned, s.channel,
				       s.source, s.external_ref, b.id AS batch_id, b.file_name
				""" + where.replace("FROM sales_transaction s", """
				FROM sales_transaction s
				JOIN product p ON p.id = s.product_id
				JOIN warehouse w ON w.id = s.warehouse_id
				JOIN import_batch b ON b.id = s.import_batch_id""")
				+ " ORDER BY s.sold_on DESC, p.sku, w.code LIMIT :limit OFFSET :offset")
			.param("org", member.organizationId())
			.param("product", product)
			.param("warehouse", warehouse)
			.param("from", from)
			.param("to", to)
			.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> new SaleView(rs.getObject("id", UUID.class), rs.getObject("sold_on", LocalDate.class),
					rs.getObject("product_id", UUID.class), rs.getString("sku"), rs.getString("name"),
					rs.getString("unit"), rs.getString("code"), rs.getBigDecimal("quantity"),
					rs.getBigDecimal("returned"), rs.getString("channel"), rs.getString("source"),
					rs.getString("external_ref"), rs.getObject("batch_id", UUID.class), rs.getString("file_name")))
			.list();
		return new SalesPage(items, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit),
				(BigDecimal) totals[1], (BigDecimal) totals[2], (LocalDate) totals[3], (LocalDate) totals[4]);
	}
}
