package com.stockpilot.analytics;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.analytics.AnalyticsService.Classified;
import com.stockpilot.audit.AuditLog;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.shared.ApiException;

/**
 * CSV downloads of the analytics lists and the stock ledger. Text that a spreadsheet would run as
 * a formula is prefixed with an apostrophe, so a product named "=HYPERLINK(...)" stays text.
 */
@RestController
class ExportController {

	/** The stock ledger export stops at this many movements, newest first. */
	static final int MOVEMENT_LIMIT = 50_000;

	private final AnalyticsService analytics;
	private final AnalyticsController lists;
	private final JdbcClient jdbc;
	private final AuditLog audit;

	ExportController(AnalyticsService analytics, AnalyticsController lists, JdbcClient jdbc, AuditLog audit) {
		this.analytics = analytics;
		this.lists = lists;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@GetMapping("/api/v1/exports/{kind}.csv")
	@Transactional
	ResponseEntity<byte[]> export(CurrentMember member, @PathVariable String kind,
			@RequestParam(required = false) UUID warehouse) {
		lists.checkWarehouse(member, warehouse);
		List<String> header;
		List<List<Object>> rows = new ArrayList<>();
		switch (kind) {
			case "stock" -> {
				header = List.of("SKU", "Product", "Category", "Unit", "Warehouse", "On hand", "Reserved", "Available",
						"Average cost", "Value", "In transit", "On order", "Expected weekly sales", "Based on",
						"Days of cover", "Stock risk");
				for (Classified c : analytics.classify(member.organizationId(), warehouse)) {
					var i = c.item();
					rows.add(Arrays.asList(i.sku(), i.name(), i.category(), i.unit(), i.warehouseCode(), i.onHand(),
							i.reserved(), i.available(), i.averageCost(), i.value(), i.inTransit(), i.onOrder(),
							i.weeklyDemand(), i.demandSource(), i.coverDays(), c.risk().name()));
				}
			}
			case "stock-risk" -> {
				header = List.of("SKU", "Product", "Unit", "Warehouse", "Risk", "Available", "In transit", "On order",
						"Expected weekly sales", "Based on", "Days of cover", "Lead time days", "Supplier",
						"Covered by goods on the way");
				for (var r : AnalyticsController.riskRows(analytics.classify(member.organizationId(), warehouse))) {
					rows.add(Arrays.asList(r.sku(), r.productName(), r.unit(), r.warehouseCode(), r.risk(), r.available(),
							r.inTransit(), r.onOrder(), r.weeklyDemand(), r.demandSource(), r.coverDays(), r.leadTimeDays(),
							r.supplierName(), r.coveredByIncoming() ? "yes" : "no"));
				}
			}
			case "excess" -> {
				header = List.of("SKU", "Product", "Category", "Unit", "Warehouse", "Available", "Expected weekly sales",
						"Days of cover", "Excess quantity", "Average cost", "Excess value");
				for (var r : AnalyticsController.excessRows(analytics.classify(member.organizationId(), warehouse))) {
					rows.add(Arrays.asList(r.sku(), r.productName(), r.category(), r.unit(), r.warehouseCode(),
							r.available(), r.weeklyDemand(), r.coverDays(), r.excessQuantity(), r.averageCost(),
							r.excessValue()));
				}
			}
			case "slow-movers" -> {
				header = List.of("SKU", "Product", "Category", "Unit", "Warehouse", "On hand", "Value",
						"Sold in the last 13 weeks", "Last sold", "Weeks of stock", "Why");
				for (var r : AnalyticsController.slowRows(analytics.classify(member.organizationId(), warehouse))) {
					rows.add(Arrays.asList(r.sku(), r.productName(), r.category(), r.unit(), r.warehouseCode(), r.onHand(),
							r.value(), r.soldLast13Weeks(), r.lastSold(), r.weeksOfStock(), r.reason()));
				}
			}
			case "upcoming-receipts" -> {
				header = List.of("Order", "Supplier", "Warehouse", "Status", "Expected", "Late", "Open lines",
						"Open value", "Currency");
				for (var r : lists.receiptRows(member, warehouse)) {
					rows.add(Arrays.asList(r.number(), r.supplierName(), r.warehouseCode(), r.status(), r.expectedOn(),
							r.late() ? "yes" : "no", r.openLines(), r.openValue(), r.currency()));
				}
			}
			case "movements" -> {
				header = List.of("Date (UTC)", "Type", "SKU", "Product", "Warehouse", "Bin", "Quantity", "On hand after",
						"Unit cost", "Value", "Reason", "Reference", "Note", "By");
				jdbc.sql("""
						SELECT m.created_at, m.type, p.sku, p.name, w.code, l.code AS bin, m.quantity, m.on_hand_after,
						       m.unit_cost, round(m.quantity * m.unit_cost, 2) AS value, m.reason, m.reference, m.note,
						       u.full_name
						FROM inventory_movement m
						JOIN product p ON p.id = m.product_id
						JOIN warehouse w ON w.id = m.warehouse_id
						LEFT JOIN location l ON l.id = m.location_id
						JOIN app_user u ON u.id = m.created_by
						WHERE m.organization_id = :org AND (CAST(:warehouse AS uuid) IS NULL OR m.warehouse_id = :warehouse)
						ORDER BY m.created_at DESC LIMIT :limit
						""")
					.param("org", member.organizationId())
					.param("warehouse", warehouse)
					.param("limit", MOVEMENT_LIMIT)
					.query((rs, n) -> rows.add(Arrays.asList(rs.getTimestamp(1).toInstant().toString(), rs.getString(2),
							rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6), rs.getBigDecimal(7),
							rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getString(11),
							rs.getString(12), rs.getString(13), rs.getString(14))))
					.list();
			}
			default -> throw ApiException.notFound("Export");
		}

		Map<String, Object> details = new LinkedHashMap<>();
		details.put("kind", kind);
		details.put("rows", rows.size());
		audit.record(member.organizationId(), member.userId(), "analytics.exported", "export", null, details);

		String file = "stockpilot-" + kind + "-" + LocalDate.now(ZoneOffset.UTC) + ".csv";
		return ResponseEntity.ok()
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file).build().toString())
			.header(HttpHeaders.CACHE_CONTROL, "no-store")
			.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
			.body(csv(header, rows).getBytes(StandardCharsets.UTF_8));
	}

	/** CSV with a byte-order mark, so spreadsheet programs read it as UTF-8. */
	static String csv(List<String> header, List<List<Object>> rows) {
		StringWriter out = new StringWriter();
		out.write('﻿');
		try (CSVPrinter printer = new CSVPrinter(out, CSVFormat.DEFAULT.builder().setRecordSeparator("\r\n").get())) {
			printer.printRecord(header);
			for (List<Object> row : rows) {
				printer.printRecord(row.stream().map(ExportController::cell).toList());
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return out.toString();
	}

	/** Numbers as plain digits; text that starts like a formula gets a leading apostrophe. */
	static String cell(Object value) {
		if (value == null) {
			return "";
		}
		if (value instanceof BigDecimal number) {
			return number.stripTrailingZeros().toPlainString();
		}
		if (value instanceof Number || value instanceof LocalDate) {
			return value.toString();
		}
		String text = value.toString();
		if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
			return "'" + text;
		}
		return text;
	}
}
