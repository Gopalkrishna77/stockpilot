package com.stockpilot.importing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.catalog.Unit;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.inventory.Ledger;
import com.stockpilot.inventory.MovementType;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.SecureTokens;

import tools.jackson.databind.json.JsonMapper;

/**
 * CSV imports in three steps: upload, check every row, then commit. Nothing is saved until the
 * commit, and rows with problems are never left out silently: either the file is fixed, or the
 * person chooses to skip them and that choice is recorded. A committed import can be undone.
 */
@Service
class ImportService {

	record RowError(int row, String field, String value, String message, boolean duplicate) {
	}

	private record Checked(List<RowError> errors, int validRows, int errorRows, int duplicateRows, List<?> valid) {
	}

	private record ProductRow(int row, String sku, String name, Unit unit, String category, String barcode,
			BigDecimal cost, String description) {
	}

	private record StockRow(int row, UUID productId, UUID warehouseId, UUID locationId, BigDecimal quantity,
			BigDecimal cost) {
	}

	private record SaleRow(int row, UUID productId, UUID warehouseId, LocalDate date, BigDecimal quantity,
			BigDecimal returned, String channel, String reference, String key) {
	}

	private record ProductRef(UUID id, Unit unit, boolean archived) {
	}

	private static final int STORED_ERRORS = 2000;

	private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");

	private static final Map<String, Unit> UNIT_NAMES = Map.ofEntries(Map.entry("each", Unit.EACH),
			Map.entry("ea", Unit.EACH), Map.entry("unit", Unit.EACH), Map.entry("units", Unit.EACH),
			Map.entry("pc", Unit.EACH), Map.entry("pcs", Unit.EACH), Map.entry("case", Unit.CASE),
			Map.entry("cs", Unit.CASE), Map.entry("pack", Unit.PACK), Map.entry("pk", Unit.PACK),
			Map.entry("bag", Unit.BAG), Map.entry("bottle", Unit.BOTTLE), Map.entry("btl", Unit.BOTTLE),
			Map.entry("kg", Unit.KG), Map.entry("kgs", Unit.KG), Map.entry("kilogram", Unit.KG),
			Map.entry("kilograms", Unit.KG), Map.entry("l", Unit.L), Map.entry("litre", Unit.L),
			Map.entry("litres", Unit.L), Map.entry("liter", Unit.L), Map.entry("liters", Unit.L),
			Map.entry("ltr", Unit.L));

	private final JdbcClient jdbc;
	private final NamedParameterJdbcTemplate batch;
	private final Ledger ledger;
	private final AuditLog audit;
	private final JsonMapper json;

	ImportService(JdbcClient jdbc, NamedParameterJdbcTemplate batch, Ledger ledger, AuditLog audit, JsonMapper json) {
		this.jdbc = jdbc;
		this.batch = batch;
		this.ledger = ledger;
		this.audit = audit;
		this.json = json;
	}

	// ---- Steps ----

	@Transactional
	UUID upload(CurrentMember member, ImportType type, String fileName, byte[] bytes) {
		require(member, type);
		String text = CsvFile.decode(bytes);
		CsvFile csv = CsvFile.parse(text);
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO import_batch (id, organization_id, type, file_name, file_hash, content, row_count, headers,
				    status, created_by, created_at)
				VALUES (:id, :org, :type, :name, :hash, :content, :rows, CAST(:headers AS jsonb), 'UPLOADED', :user, now())
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.param("type", type.name())
			.param("name", cleanFileName(fileName))
			.param("hash", SecureTokens.hash(text))
			.param("content", text)
			.param("rows", csv.rows().size())
			.param("headers", json.writeValueAsString(csv.headers()))
			.param("user", member.userId())
			.update();
		return id;
	}

	/** Checks every row against the chosen mapping and stores what is wrong. Changes nothing else. */
	@Transactional
	void validate(CurrentMember member, UUID id, Map<String, String> mapping, String dateFormat, String source) {
		Map<String, Object> b = lock(member, id);
		ImportType type = ImportType.valueOf((String) b.get("type"));
		require(member, type);
		if (!Set.of("UPLOADED", "VALIDATED").contains(b.get("status"))) {
			throw ApiException.conflict("import_closed", "This import was already committed.");
		}
		CsvFile csv = CsvFile.parse((String) b.get("content"));
		Map<String, String> chosen = checkedMapping(type, csv, mapping);
		String format = type == ImportType.SALES ? (dateFormat == null ? "ISO" : dateFormat) : null;
		String cleanSource = source == null || source.isBlank() ? null : source.strip();
		Checked checked = check(member, type, csv, chosen, format, cleanSource);

		jdbc.sql("DELETE FROM import_row_error WHERE batch_id = :id").param("id", id).update();
		List<MapSqlParameterSource> rows = checked.errors()
			.stream()
			.limit(STORED_ERRORS)
			.map(e -> new MapSqlParameterSource().addValue("batch", id)
				.addValue("row", e.row())
				.addValue("field", e.field())
				.addValue("value", e.value() == null ? null : e.value().length() > 200 ? e.value().substring(0, 200) : e.value())
				.addValue("message", e.message())
				.addValue("duplicate", e.duplicate()))
			.toList();
		batch.batchUpdate("""
				INSERT INTO import_row_error (batch_id, row_number, field, value, message, duplicate)
				VALUES (:batch, :row, :field, :value, :message, :duplicate)
				""", rows.toArray(MapSqlParameterSource[]::new));
		jdbc.sql("""
				UPDATE import_batch SET status = 'VALIDATED', mapping = CAST(:mapping AS jsonb), date_format = :format,
				       source = :source, valid_rows = :valid, error_rows = :errors, duplicate_rows = :duplicates,
				       version = version + 1
				WHERE id = :id
				""")
			.param("mapping", json.writeValueAsString(chosen))
			.param("format", format)
			.param("source", cleanSource)
			.param("valid", checked.validRows())
			.param("errors", checked.errorRows())
			.param("duplicates", checked.duplicateRows())
			.param("id", id)
			.update();
	}

	/**
	 * Saves the valid rows, checking them again first in case something changed since. Rows with
	 * problems block the commit unless the person explicitly chose to skip them.
	 */
	@Transactional
	@SuppressWarnings("unchecked")
	void commit(CurrentMember member, UUID id, boolean skipInvalid) {
		Map<String, Object> b = lock(member, id);
		ImportType type = ImportType.valueOf((String) b.get("type"));
		require(member, type);
		if (!"VALIDATED".equals(b.get("status"))) {
			throw ApiException.conflict("not_validated",
					"COMMITTED".equals(b.get("status")) || "UNDONE".equals(b.get("status"))
							? "This import was already committed." : "Check the rows before committing.");
		}
		alreadyImported(member, type, (byte[]) b.get("file_hash"));
		CsvFile csv = CsvFile.parse((String) b.get("content"));
		Map<String, String> mapping = json.readValue(b.get("mapping").toString(), Map.class);
		Checked checked = check(member, type, csv, mapping, (String) b.get("date_format"), (String) b.get("source"));
		if (checked.errorRows() > 0 && !skipInvalid) {
			throw ApiException.conflict("rows_have_problems", checked.errorRows() + (checked.errorRows() == 1
					? " row has a problem." : " rows have problems.")
					+ " Fix the file and upload it again, or choose to skip those rows.");
		}
		if (checked.validRows() == 0) {
			throw ApiException.conflict("nothing_to_import", "There are no valid rows to import.");
		}
		switch (type) {
			case PRODUCTS -> commitProducts(member, id, (List<ProductRow>) checked.valid());
			case OPENING_STOCK -> commitStock(member, id, (List<StockRow>) checked.valid());
			case SALES -> commitSales(member, id, (List<SaleRow>) checked.valid(), (String) b.get("source"));
		}
		jdbc.sql("""
				UPDATE import_batch SET status = 'COMMITTED', committed_by = :user, committed_at = now(),
				       valid_rows = :valid, error_rows = :errors, duplicate_rows = :duplicates,
				       skipped_rows = :skipped, version = version + 1
				WHERE id = :id
				""")
			.param("user", member.userId())
			.param("valid", checked.validRows())
			.param("errors", checked.errorRows())
			.param("duplicates", checked.duplicateRows())
			.param("skipped", checked.errorRows())
			.param("id", id)
			.update();
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("type", type.name());
		details.put("file", b.get("file_name"));
		details.put("rows", checked.validRows());
		details.put("skipped", checked.errorRows());
		audit.record(member.organizationId(), member.userId(), "import.committed", "import", id, details);
	}

	/**
	 * Takes a committed import back out: sales rows are removed, opening stock is reversed in the
	 * ledger, and imported products are archived (they may already be in use, so not deleted).
	 */
	@Transactional
	void undo(CurrentMember member, UUID id) {
		Map<String, Object> b = lock(member, id);
		ImportType type = ImportType.valueOf((String) b.get("type"));
		require(member, type);
		if (!"COMMITTED".equals(b.get("status"))) {
			throw ApiException.conflict("not_committed", "Only a committed import can be undone.");
		}
		switch (type) {
			case SALES -> jdbc.sql("DELETE FROM sales_transaction WHERE import_batch_id = :id").param("id", id).update();
			case PRODUCTS -> jdbc.sql("""
					UPDATE product SET archived_at = now(), updated_at = now(), version = version + 1
					WHERE archived_at IS NULL AND id IN
					    (SELECT entity_id FROM import_created WHERE batch_id = :id AND entity_type = 'PRODUCT')
					""").param("id", id).update();
			case OPENING_STOCK -> undoStock(member, id);
		}
		jdbc.sql("""
				UPDATE import_batch SET status = 'UNDONE', undone_by = :user, undone_at = now(), version = version + 1
				WHERE id = :id
				""").param("user", member.userId()).param("id", id).update();
		audit.record(member.organizationId(), member.userId(), "import.undone", "import", id,
				Map.of("type", type.name(), "file", b.get("file_name")));
	}

	// ---- Checking rows ----

	private Checked check(CurrentMember member, ImportType type, CsvFile csv, Map<String, String> mapping,
			String dateFormat, String source) {
		return switch (type) {
			case PRODUCTS -> checkProducts(member, csv, mapping);
			case OPENING_STOCK -> checkStock(member, csv, mapping);
			case SALES -> checkSales(member, csv, mapping, dateFormat, source);
		};
	}

	private Checked checkProducts(CurrentMember member, CsvFile csv, Map<String, String> mapping) {
		Map<String, ProductRef> products = products(member);
		Set<String> barcodes = new HashSet<>(jdbc.sql("""
				SELECT barcode FROM product WHERE organization_id = :org AND barcode IS NOT NULL
				""").param("org", member.organizationId()).query(String.class).list());
		Rows rows = new Rows(csv, mapping);
		Set<String> seenSkus = new HashSet<>();
		Set<String> seenBarcodes = new HashSet<>();
		List<ProductRow> valid = new ArrayList<>();
		for (int i = 0; i < csv.rows().size(); i++) {
			Row r = rows.row(i);
			String sku = r.required("sku");
			if (sku != null && !sku.matches("[A-Za-z0-9][A-Za-z0-9._/-]{0,39}")) {
				r.error("sku", sku, "Use up to 40 letters, digits, . _ / or -, starting with a letter or digit.");
			}
			else if (sku != null && products.containsKey(sku.toLowerCase(Locale.ROOT))) {
				r.duplicate("sku", sku, "A product with this SKU already exists.");
			}
			else if (sku != null && !seenSkus.add(sku.toLowerCase(Locale.ROOT))) {
				r.duplicate("sku", sku, "This SKU appears earlier in the file.");
			}
			String name = r.required("name");
			if (name != null && name.length() > 200) {
				r.error("name", name, "Use 200 characters or fewer.");
			}
			Unit unit = r.unit("unit");
			String category = r.optional("category");
			if (category != null && category.length() > 60) {
				r.error("category", category, "Use 60 characters or fewer.");
			}
			String barcode = r.optional("barcode");
			if (barcode != null && !barcode.matches("[0-9]{8}|[0-9]{12,14}")) {
				r.error("barcode", barcode, "Use 8, 12, 13 or 14 digits.");
			}
			else if (barcode != null && (barcodes.contains(barcode) || !seenBarcodes.add(barcode))) {
				r.duplicate("barcode", barcode, "Another product already has this barcode.");
			}
			BigDecimal cost = r.money("unitCost");
			String description = r.optional("description");
			if (description != null && description.length() > 2000) {
				r.error("description", null, "Use 2000 characters or fewer.");
			}
			if (r.ok()) {
				valid.add(new ProductRow(r.number(), sku, name, unit, category, barcode, cost, description));
			}
		}
		return rows.result(valid);
	}

	private Checked checkStock(CurrentMember member, CsvFile csv, Map<String, String> mapping) {
		Map<String, ProductRef> products = products(member);
		Map<String, UUID> warehouses = warehouses(member);
		Map<String, UUID> locations = locations(member);
		Set<String> withMovements = new HashSet<>(jdbc.sql("""
				SELECT DISTINCT product_id::text || '|' || warehouse_id::text FROM inventory_movement
				WHERE organization_id = :org
				""").param("org", member.organizationId()).query(String.class).list());
		Rows rows = new Rows(csv, mapping);
		Set<String> seen = new HashSet<>();
		List<StockRow> valid = new ArrayList<>();
		for (int i = 0; i < csv.rows().size(); i++) {
			Row r = rows.row(i);
			ProductRef product = r.product(products);
			UUID warehouse = r.warehouse(warehouses);
			UUID location = null;
			String bin = r.optional("location");
			if (bin != null && warehouse != null) {
				location = locations.get(warehouse + "|" + bin.toUpperCase(Locale.ROOT));
				if (location == null) {
					r.error("location", bin, "This warehouse has no bin with this code.");
				}
			}
			BigDecimal quantity = r.quantity("quantity", product, false);
			BigDecimal cost = r.money("unitCost");
			if (product != null && warehouse != null) {
				String key = product.id() + "|" + warehouse;
				if (withMovements.contains(key)) {
					r.duplicate("sku", r.optional("sku"),
							"This product already has stock movements in this warehouse. Use a stock count instead.");
				}
				else if (!seen.add(key)) {
					r.duplicate("sku", r.optional("sku"), "This product and warehouse appear earlier in the file.");
				}
			}
			if (r.ok()) {
				valid.add(new StockRow(r.number(), product.id(), warehouse, location, quantity, cost));
			}
		}
		return rows.result(valid);
	}

	private Checked checkSales(CurrentMember member, CsvFile csv, Map<String, String> mapping, String dateFormat,
			String source) {
		Map<String, ProductRef> products = products(member);
		Map<String, UUID> warehouses = warehouses(member);
		DateTimeFormatter dates = switch (dateFormat) {
			case "DMY" -> DateTimeFormatter.ofPattern("d[/][-][.]M[/][-][.]uuuu");
			case "MDY" -> DateTimeFormatter.ofPattern("M[/][-][.]d[/][-][.]uuuu");
			default -> DateTimeFormatter.ISO_LOCAL_DATE;
		};
		dates = dates.withResolverStyle(ResolverStyle.STRICT);
		LocalDate today = LocalDate.now(ZoneId.of(jdbc.sql("SELECT time_zone FROM organization WHERE id = :org")
			.param("org", member.organizationId())
			.query(String.class)
			.single()));
		Rows rows = new Rows(csv, mapping);
		List<SaleRow> candidates = new ArrayList<>();
		for (int i = 0; i < csv.rows().size(); i++) {
			Row r = rows.row(i);
			LocalDate date = null;
			String text = r.required("date");
			if (text != null) {
				try {
					date = LocalDate.parse(text, dates);
					if (date.isAfter(today)) {
						r.error("date", text, "This date is in the future.");
					}
					else if (date.getYear() < 2000) {
						r.error("date", text, "Use a date from the year 2000 onwards.");
					}
				}
				catch (DateTimeParseException ex) {
					r.error("date", text, "Not a date in the chosen format ("
							+ switch (dateFormat) {
								case "DMY" -> "day/month/year, such as 31/12/2026";
								case "MDY" -> "month/day/year, such as 12/31/2026";
								default -> "year-month-day, such as 2026-12-31";
							} + ").");
				}
			}
			ProductRef product = r.product(products);
			UUID warehouse = r.warehouse(warehouses);
			BigDecimal quantity = r.quantity("quantity", product, true);
			BigDecimal returned = r.optional("returned") == null ? BigDecimal.ZERO.setScale(3)
					: r.quantity("returned", product, true);
			if (quantity != null && returned != null && quantity.signum() == 0 && returned.signum() == 0) {
				r.error("quantity", "0", "Both quantities are zero, so there is nothing to record.");
			}
			String channel = r.optional("channel");
			if (channel != null && channel.length() > 40) {
				r.error("channel", channel, "Use 40 characters or fewer.");
			}
			String reference = r.optional("reference");
			if (reference != null && reference.length() > 60) {
				r.error("reference", reference, "Use 60 characters or fewer.");
			}
			if (r.ok()) {
				String key = reference != null
						? "ref|" + (source == null ? "" : source.toLowerCase(Locale.ROOT)) + "|" + reference.toLowerCase(Locale.ROOT)
								+ "|" + product.id()
						: "row|" + date + "|" + product.id() + "|" + warehouse + "|" + quantity.toPlainString() + "|"
								+ returned.toPlainString() + "|" + (channel == null ? "" : channel.toLowerCase(Locale.ROOT));
				candidates.add(new SaleRow(r.number(), product.id(), warehouse, date, quantity, returned, channel,
						reference, key));
			}
		}
		// Duplicates of sales already recorded, or of earlier rows in this file.
		Set<String> existing = new HashSet<>();
		List<String> keys = candidates.stream().map(SaleRow::key).toList();
		for (int from = 0; from < keys.size(); from += 1000) {
			existing.addAll(jdbc.sql("""
					SELECT dedupe_key FROM sales_transaction WHERE organization_id = :org AND dedupe_key IN (:keys)
					""")
				.param("org", member.organizationId())
				.param("keys", keys.subList(from, Math.min(keys.size(), from + 1000)))
				.query(String.class)
				.list());
		}
		Set<String> seen = new HashSet<>();
		List<SaleRow> valid = new ArrayList<>();
		for (SaleRow sale : candidates) {
			if (existing.contains(sale.key())) {
				rows.duplicateAt(sale.row(), sale.reference() != null ? "reference" : null, sale.reference(),
						sale.reference() != null ? "A sale with this order number was already imported."
								: "The same sale (date, product, warehouse and quantities) was already imported.");
			}
			else if (!seen.add(sale.key())) {
				rows.duplicateAt(sale.row(), sale.reference() != null ? "reference" : null, sale.reference(),
						"This sale appears earlier in the file.");
			}
			else {
				valid.add(sale);
			}
		}
		return rows.result(valid);
	}

	// ---- Committing ----

	private void commitProducts(CurrentMember member, UUID batchId, List<ProductRow> valid) {
		Map<String, UUID> categories = new HashMap<>();
		jdbc.sql("SELECT id, name FROM product_category WHERE organization_id = :org")
			.param("org", member.organizationId())
			.query((rs, n) -> categories.put(rs.getString("name").toLowerCase(Locale.ROOT), rs.getObject("id", UUID.class)))
			.list();
		List<MapSqlParameterSource> productRows = new ArrayList<>();
		for (ProductRow p : valid) {
			UUID category = null;
			if (p.category() != null) {
				category = categories.get(p.category().toLowerCase(Locale.ROOT));
				if (category == null) {
					category = UUID.randomUUID();
					jdbc.sql("""
							INSERT INTO product_category (id, organization_id, name, created_at) VALUES (:id, :org, :name, now())
							""").param("id", category).param("org", member.organizationId()).param("name", p.category()).update();
					created(batchId, "CATEGORY", category);
					categories.put(p.category().toLowerCase(Locale.ROOT), category);
				}
			}
			UUID id = UUID.randomUUID();
			productRows.add(new MapSqlParameterSource().addValue("id", id)
				.addValue("org", member.organizationId())
				.addValue("sku", p.sku())
				.addValue("name", p.name())
				.addValue("category", category)
				.addValue("unit", p.unit().name())
				.addValue("barcode", p.barcode())
				.addValue("cost", p.cost())
				.addValue("description", p.description()));
		}
		batch.batchUpdate("""
				INSERT INTO product (id, organization_id, sku, name, category_id, unit, barcode, unit_cost, description,
				    created_at, updated_at)
				VALUES (:id, :org, :sku, :name, :category, :unit, :barcode, :cost, :description, now(), now())
				""", productRows.toArray(MapSqlParameterSource[]::new));
		batch.batchUpdate("""
				INSERT INTO import_created (batch_id, entity_type, entity_id) VALUES (:batch, 'PRODUCT', :id)
				""", productRows.stream()
			.map(p -> new MapSqlParameterSource().addValue("batch", batchId).addValue("id", p.getValue("id")))
			.toArray(MapSqlParameterSource[]::new));
	}

	private void commitStock(CurrentMember member, UUID batchId, List<StockRow> valid) {
		for (StockRow s : valid) {
			Ledger.Posted posted = ledger.post(new Ledger.Posting(member.organizationId(), member.userId(),
					s.productId(), s.warehouseId(), s.locationId(), MovementType.RECEIPT, s.quantity(), s.cost(), null,
					"Opening stock (import)", null, null, null, null, "import-" + batchId + "-" + s.row(),
					BigDecimal.ZERO, false));
			created(batchId, "MOVEMENT", posted.movementId());
		}
	}

	private void commitSales(CurrentMember member, UUID batchId, List<SaleRow> valid, String source) {
		batch.batchUpdate("""
				INSERT INTO sales_transaction (id, organization_id, import_batch_id, product_id, warehouse_id, sold_on,
				    quantity, returned, channel, source, external_ref, dedupe_key, created_at)
				VALUES (:id, :org, :batch, :product, :warehouse, :date, :quantity, :returned, :channel, :source,
				    :reference, :key, now())
				""", valid.stream()
			.map(s -> new MapSqlParameterSource().addValue("id", UUID.randomUUID())
				.addValue("org", member.organizationId())
				.addValue("batch", batchId)
				.addValue("product", s.productId())
				.addValue("warehouse", s.warehouseId())
				.addValue("date", s.date())
				.addValue("quantity", s.quantity())
				.addValue("returned", s.returned())
				.addValue("channel", s.channel())
				.addValue("source", source)
				.addValue("reference", s.reference())
				.addValue("key", s.key()))
			.toArray(MapSqlParameterSource[]::new));
	}

	/** Reverses each opening-stock movement. Refused when that stock has since been shipped or moved. */
	private void undoStock(CurrentMember member, UUID batchId) {
		List<Map<String, Object>> movements = jdbc.sql("""
				SELECT m.id, m.product_id, m.warehouse_id, m.location_id, m.quantity, m.unit_cost
				FROM import_created c JOIN inventory_movement m ON m.id = c.entity_id
				WHERE c.batch_id = :batch AND c.entity_type = 'MOVEMENT'
				  AND NOT EXISTS (SELECT 1 FROM inventory_movement r WHERE r.reverses_id = m.id)
				""").param("batch", batchId).query().listOfRows();
		try {
			for (Map<String, Object> m : movements) {
				ledger.post(new Ledger.Posting(member.organizationId(), member.userId(), (UUID) m.get("product_id"),
						(UUID) m.get("warehouse_id"), (UUID) m.get("location_id"), MovementType.REVERSAL,
						((BigDecimal) m.get("quantity")).negate(), (BigDecimal) m.get("unit_cost"), null, null,
						"Import undone", null, null, (UUID) m.get("id"), null, BigDecimal.ZERO, false));
			}
		}
		catch (ApiException ex) {
			if (!"not_enough_stock".equals(ex.code())) {
				throw ex;
			}
			throw ApiException.conflict("stock_in_use", "This import can't be undone, because some of its stock has "
					+ "been shipped or moved since: " + ex.getMessage() + " Correct it with a stock count instead.");
		}
	}

	// ---- Shared ----

	private void require(CurrentMember member, ImportType type) {
		member.require(Permission.RUN_IMPORTS);
		if (type.alsoNeeds() != null) {
			member.require(type.alsoNeeds());
		}
	}

	private Map<String, Object> lock(CurrentMember member, UUID id) {
		return jdbc.sql("SELECT * FROM import_batch WHERE id = :id AND organization_id = :org FOR UPDATE")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Import"));
	}

	private void alreadyImported(CurrentMember member, ImportType type, byte[] hash) {
		var earlier = jdbc.sql("""
				SELECT file_name, committed_at FROM import_batch
				WHERE organization_id = :org AND type = :type AND file_hash = :hash AND status = 'COMMITTED'
				""")
			.param("org", member.organizationId())
			.param("type", type.name())
			.param("hash", hash)
			.query()
			.listOfRows();
		if (!earlier.isEmpty()) {
			throw ApiException.conflict("file_already_imported", "This exact file was already imported as \""
					+ earlier.getFirst().get("file_name") + "\". Undo that import first if you want to import it again.");
		}
	}

	/** The mapping must name real columns, cover every required field, and use each column once. */
	private static Map<String, String> checkedMapping(ImportType type, CsvFile csv, Map<String, String> mapping) {
		Map<String, String> chosen = new LinkedHashMap<>();
		Set<String> used = new HashSet<>();
		for (ImportType.Field field : type.fields()) {
			String header = mapping == null ? null : mapping.get(field.name());
			if (header == null || header.isBlank()) {
				if (field.required()) {
					throw ApiException.field(HttpStatus.BAD_REQUEST, "field_not_mapped", field.name(),
							"Choose the column that holds " + field.label().toLowerCase(Locale.ROOT) + ".");
				}
				continue;
			}
			if (!csv.headers().contains(header)) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_column", field.name(),
						"There is no column called \"" + header + "\" in this file.");
			}
			if (!used.add(header)) {
				throw ApiException.field(HttpStatus.BAD_REQUEST, "column_used_twice", field.name(),
						"The column \"" + header + "\" is already used for another field.");
			}
			chosen.put(field.name(), header);
		}
		return chosen;
	}

	/** Suggests a column for each field from the header names. */
	static Map<String, String> suggest(ImportType type, List<String> headers) {
		Map<String, String> suggested = new LinkedHashMap<>();
		Set<String> used = new HashSet<>();
		for (ImportType.Field field : type.fields()) {
			for (String alias : field.aliases()) {
				var match = headers.stream()
					.filter(h -> !used.contains(h) && ImportType.normalize(h).equals(alias))
					.findFirst();
				if (match.isPresent()) {
					suggested.put(field.name(), match.get());
					used.add(match.get());
					break;
				}
			}
		}
		return suggested;
	}

	private Map<String, ProductRef> products(CurrentMember member) {
		Map<String, ProductRef> products = new HashMap<>();
		jdbc.sql("SELECT id, sku, unit, archived_at IS NOT NULL AS archived FROM product WHERE organization_id = :org")
			.param("org", member.organizationId())
			.query((rs, n) -> products.put(rs.getString("sku").toLowerCase(Locale.ROOT),
					new ProductRef(rs.getObject("id", UUID.class), Unit.valueOf(rs.getString("unit")),
							rs.getBoolean("archived"))))
			.list();
		return products;
	}

	private Map<String, UUID> warehouses(CurrentMember member) {
		Map<String, UUID> warehouses = new HashMap<>();
		jdbc.sql("SELECT id, code FROM warehouse WHERE organization_id = :org AND archived_at IS NULL")
			.param("org", member.organizationId())
			.query((rs, n) -> warehouses.put(rs.getString("code"), rs.getObject("id", UUID.class)))
			.list();
		return warehouses;
	}

	private Map<String, UUID> locations(CurrentMember member) {
		Map<String, UUID> locations = new HashMap<>();
		jdbc.sql("SELECT id, warehouse_id, code FROM location WHERE organization_id = :org AND archived_at IS NULL")
			.param("org", member.organizationId())
			.query((rs, n) -> locations.put(rs.getObject("warehouse_id", UUID.class) + "|" + rs.getString("code"),
					rs.getObject("id", UUID.class)))
			.list();
		return locations;
	}

	private void created(UUID batchId, String type, UUID id) {
		jdbc.sql("INSERT INTO import_created (batch_id, entity_type, entity_id) VALUES (:batch, :type, :id)")
			.param("batch", batchId)
			.param("type", type)
			.param("id", id)
			.update();
	}

	private static String cleanFileName(String name) {
		String base = name == null ? "upload.csv" : name.replaceAll("^.*[\\\\/]", "").strip();
		base = base.replaceAll("[\\p{Cntrl}]", "");
		if (base.isEmpty()) {
			base = "upload.csv";
		}
		return base.length() > 200 ? base.substring(0, 200) : base;
	}

	/** Collects the problems found in every row of one file. */
	private static final class Rows {

		private final CsvFile csv;
		private final Map<String, String> mapping;
		private final List<RowError> errors = new ArrayList<>();
		private final Set<Integer> badRows = new HashSet<>();
		private final Set<Integer> duplicateRows = new HashSet<>();

		Rows(CsvFile csv, Map<String, String> mapping) {
			this.csv = csv;
			this.mapping = mapping;
		}

		Row row(int index) {
			return new Row(this, csv.rows().get(index), index + 2);
		}

		String value(List<String> row, String field) {
			String header = mapping.get(field);
			return header == null ? "" : csv.value(row, header).strip();
		}

		void add(int row, String field, String value, String message, boolean duplicate) {
			errors.add(new RowError(row, field, value, message, duplicate));
			badRows.add(row);
			if (duplicate) {
				duplicateRows.add(row);
			}
		}

		void duplicateAt(int row, String field, String value, String message) {
			add(row, field, value, message, true);
		}

		Checked result(List<?> valid) {
			errors.sort(java.util.Comparator.comparingInt(RowError::row));
			return new Checked(List.copyOf(errors), valid.size(), badRows.size(), duplicateRows.size(), valid);
		}
	}

	/** One row being checked. Each check records its own problem and returns null when the value is unusable. */
	private static final class Row {

		private final Rows rows;
		private final List<String> values;
		private final int number;
		private boolean ok = true;

		Row(Rows rows, List<String> values, int number) {
			this.rows = rows;
			this.values = values;
			this.number = number;
		}

		int number() {
			return number;
		}

		boolean ok() {
			return ok;
		}

		void error(String field, String value, String message) {
			ok = false;
			rows.add(number, field, value, message, false);
		}

		void duplicate(String field, String value, String message) {
			ok = false;
			rows.add(number, field, value, message, true);
		}

		String optional(String field) {
			String v = rows.value(values, field);
			return v.isEmpty() ? null : v;
		}

		String required(String field) {
			String v = optional(field);
			if (v == null) {
				error(field, null, "This is empty, but it is required.");
			}
			return v;
		}

		Unit unit(String field) {
			String v = required(field);
			if (v == null) {
				return null;
			}
			Unit unit = Unit.parse(v.toUpperCase(Locale.ROOT));
			if (unit == null) {
				unit = UNIT_NAMES.get(v.toLowerCase(Locale.ROOT));
			}
			if (unit == null) {
				error(field, v, "Use one of: EACH, CASE, PACK, BAG, BOTTLE, KG, L.");
			}
			return unit;
		}

		ProductRef product(Map<String, ProductRef> products) {
			String sku = required("sku");
			if (sku == null) {
				return null;
			}
			ProductRef product = products.get(sku.toLowerCase(Locale.ROOT));
			if (product == null) {
				error("sku", sku, "There is no product with this SKU. Import or add the product first.");
				return null;
			}
			if (product.archived()) {
				error("sku", sku, "This product is archived.");
				return null;
			}
			return product;
		}

		UUID warehouse(Map<String, UUID> warehouses) {
			String code = required("warehouse");
			if (code == null) {
				return null;
			}
			UUID id = warehouses.get(code.toUpperCase(Locale.ROOT));
			if (id == null) {
				error("warehouse", code, "There is no active warehouse with this code.");
			}
			return id;
		}

		/** A quantity in the product's unit: zero allowed only where {@code zeroAllowed}. */
		BigDecimal quantity(String field, ProductRef product, boolean zeroAllowed) {
			String v = required(field);
			BigDecimal q = number(field, v);
			if (q == null) {
				return null;
			}
			if (q.signum() < 0 || (!zeroAllowed && q.signum() == 0)) {
				error(field, v, zeroAllowed ? "Use 0 or more." : "Use a quantity above 0.");
				return null;
			}
			if (product != null && !product.unit().fits(q)) {
				error(field, v, product.unit().decimals() == 0 ? "Use a whole number for this product."
						: "Use at most 3 decimal places.");
				return null;
			}
			if (q.precision() - q.scale() > 12) {
				error(field, v, "This number is too large.");
				return null;
			}
			return q.setScale(3, java.math.RoundingMode.UNNECESSARY);
		}

		BigDecimal money(String field) {
			String v = optional(field);
			if (v == null) {
				return null;
			}
			BigDecimal amount = number(field, v.startsWith("$") ? v.substring(1) : v);
			if (amount == null) {
				return null;
			}
			if (amount.signum() < 0) {
				error(field, v, "A cost can't be negative.");
				return null;
			}
			if (amount.stripTrailingZeros().scale() > 4 || amount.precision() - amount.scale() > 15) {
				error(field, v, "Use at most 4 decimal places.");
				return null;
			}
			return amount.setScale(4, java.math.RoundingMode.UNNECESSARY);
		}

		private BigDecimal number(String field, String v) {
			if (v == null) {
				return null;
			}
			if (!NUMBER.matcher(v).matches()) {
				error(field, v, v.matches("[0-9.,]+") && v.contains(",")
						? "Use digits only, without thousands separators, and a dot for decimals." : "Not a number.");
				return null;
			}
			return new BigDecimal(v);
		}
	}
}
