package com.stockpilot.importing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;
import com.stockpilot.shared.PageResponse;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@RestController
class ImportController {

	record ValidateRequest(Map<String, String> mapping,
			@Pattern(regexp = "ISO|DMY|MDY", message = "Choose a date format from the list.") String dateFormat,
			@Size(max = 60, message = "Use 60 characters or fewer.") String source) {
	}

	record CommitRequest(Boolean skipInvalid) {
	}

	record FieldView(String name, String label, boolean required) {
	}

	record BatchView(UUID id, String type, String fileName, String status, int rowCount, List<String> headers,
			Map<String, String> mapping, Map<String, String> suggested, List<FieldView> fields,
			List<List<String>> sample, String source, String dateFormat, int validRows, int errorRows,
			int duplicateRows, int skippedRows, String createdBy, Instant createdAt, Instant committedAt,
			Instant undoneAt, boolean canAct) {
	}

	record ErrorView(int row, String field, String value, String message, boolean duplicate) {
	}

	private final ImportService imports;
	private final JdbcClient jdbc;
	private final JsonMapper json;

	ImportController(ImportService imports, JdbcClient jdbc, JsonMapper json) {
		this.imports = imports;
		this.jdbc = jdbc;
		this.json = json;
	}

	@GetMapping("/api/v1/imports")
	List<BatchView> list(CurrentMember member) {
		return jdbc.sql("SELECT id FROM import_batch WHERE organization_id = :org ORDER BY created_at DESC LIMIT 100")
			.param("org", member.organizationId())
			.query(UUID.class)
			.list()
			.stream()
			.map(id -> view(member, id, false))
			.toList();
	}

	@PostMapping("/api/v1/imports")
	@ResponseStatus(HttpStatus.CREATED)
	BatchView upload(CurrentMember member, @RequestParam String type, @RequestParam MultipartFile file)
			throws IOException {
		if (file.isEmpty()) {
			throw ApiException.badRequest("empty_file", "This file is empty.");
		}
		return view(member, imports.upload(member, type(type), file.getOriginalFilename(), file.getBytes()), true);
	}

	@GetMapping("/api/v1/imports/{id}")
	BatchView get(CurrentMember member, @PathVariable UUID id) {
		return view(member, id, true);
	}

	@PostMapping("/api/v1/imports/{id}/validate")
	BatchView validate(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody ValidateRequest body) {
		imports.validate(member, id, body.mapping(), body.dateFormat(), body.source());
		return view(member, id, true);
	}

	@PostMapping("/api/v1/imports/{id}/commit")
	BatchView commit(CurrentMember member, @PathVariable UUID id, @RequestBody CommitRequest body) {
		imports.commit(member, id, Boolean.TRUE.equals(body.skipInvalid()));
		return view(member, id, true);
	}

	@PostMapping("/api/v1/imports/{id}/undo")
	BatchView undo(CurrentMember member, @PathVariable UUID id) {
		imports.undo(member, id);
		return view(member, id, true);
	}

	@GetMapping("/api/v1/imports/{id}/errors")
	PageResponse<ErrorView> errors(CurrentMember member, @PathVariable UUID id,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
		find(member, id);
		int limit = Math.clamp(size, 1, 200);
		long total = jdbc.sql("SELECT count(*) FROM import_row_error WHERE batch_id = :id").param("id", id)
			.query(Long.class)
			.single();
		List<ErrorView> items = jdbc.sql("""
				SELECT row_number, field, value, message, duplicate FROM import_row_error WHERE batch_id = :id
				ORDER BY row_number, id LIMIT :limit OFFSET :offset
				""")
			.param("id", id)
			.param("limit", limit)
			.param("offset", Math.max(page, 0) * limit)
			.query((rs, n) -> new ErrorView(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
					rs.getBoolean(5)))
			.list();
		return new PageResponse<>(items, Math.max(page, 0), limit, total, (int) ((total + limit - 1) / limit));
	}

	/** Every problem as a CSV file, to work through next to the original. */
	@GetMapping("/api/v1/imports/{id}/errors.csv")
	ResponseEntity<byte[]> errorReport(CurrentMember member, @PathVariable UUID id) {
		Map<String, Object> batch = find(member, id);
		StringBuilder csv = new StringBuilder("﻿row,column,value,problem\r\n");
		jdbc.sql("SELECT row_number, field, value, message FROM import_row_error WHERE batch_id = :id ORDER BY row_number, id")
			.param("id", id)
			.query((rs, n) -> csv.append(rs.getInt(1))
				.append(',')
				.append(cell(rs.getString(2)))
				.append(',')
				.append(cell(rs.getString(3)))
				.append(',')
				.append(cell(rs.getString(4)))
				.append("\r\n"))
			.list();
		String name = ((String) batch.get("file_name")).replaceAll("(?i)\\.csv$", "") + "-problems.csv";
		return ResponseEntity.ok()
			.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString())
			.body(csv.toString().getBytes(StandardCharsets.UTF_8));
	}

	@GetMapping("/api/v1/imports/templates/{type}")
	ResponseEntity<byte[]> template(CurrentMember member, @PathVariable String type) {
		ImportType t = type(type);
		return ResponseEntity.ok()
			.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(t.name().toLowerCase(Locale.ROOT) + "-template.csv").build().toString())
			.body(("﻿" + t.template()).getBytes(StandardCharsets.UTF_8));
	}

	private static ImportType type(String type) {
		try {
			return ImportType.valueOf(type.toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.field(HttpStatus.BAD_REQUEST, "unknown_type", "type", "Choose what you are importing.");
		}
	}

	private Map<String, Object> find(CurrentMember member, UUID id) {
		return jdbc.sql("""
				SELECT b.*, u.full_name FROM import_batch b JOIN app_user u ON u.id = b.created_by
				WHERE b.id = :id AND b.organization_id = :org
				""")
			.param("id", id)
			.param("org", member.organizationId())
			.query()
			.listOfRows()
			.stream()
			.findFirst()
			.orElseThrow(() -> ApiException.notFound("Import"));
	}

	private BatchView view(CurrentMember member, UUID id, boolean full) {
		Map<String, Object> b = find(member, id);
		ImportType type = ImportType.valueOf((String) b.get("type"));
		List<String> headers = json.readValue(b.get("headers").toString(), new TypeReference<List<String>>() {
		});
		Map<String, String> mapping = b.get("mapping") == null ? null
				: json.readValue(b.get("mapping").toString(), new TypeReference<Map<String, String>>() {
				});
		List<List<String>> sample = full ? CsvFile.parse((String) b.get("content")).rows().stream().limit(5).toList()
				: List.of();
		boolean canAct = member.can(Permission.RUN_IMPORTS) && (type.alsoNeeds() == null || member.can(type.alsoNeeds()));
		return new BatchView(id, type.name(), (String) b.get("file_name"), (String) b.get("status"),
				(Integer) b.get("row_count"), headers, mapping, full ? ImportService.suggest(type, headers) : Map.of(),
				type.fields().stream().map(f -> new FieldView(f.name(), f.label(), f.required())).toList(), sample,
				(String) b.get("source"), (String) b.get("date_format"), (Integer) b.get("valid_rows"),
				(Integer) b.get("error_rows"), (Integer) b.get("duplicate_rows"), (Integer) b.get("skipped_rows"),
				(String) b.get("full_name"), instant(b.get("created_at")), instant(b.get("committed_at")),
				instant(b.get("undone_at")), canAct);
	}

	private static Instant instant(Object value) {
		return value == null ? null : ((java.sql.Timestamp) value).toInstant();
	}

	/** Quotes a value, and stops spreadsheets reading it as a formula. */
	private static String cell(String value) {
		if (value == null) {
			return "";
		}
		String v = value.matches("^[=+\\-@\\t\\r].*") ? "'" + value : value;
		return "\"" + v.replace("\"", "\"\"") + "\"";
	}
}
