package com.stockpilot.importing;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;

import com.stockpilot.shared.ApiException;

/**
 * A parsed CSV file: a header row and data rows, as text. Values are only ever treated as data.
 * Row numbers count the header as row 1, as a spreadsheet would show them.
 */
record CsvFile(List<String> headers, List<List<String>> rows) {

	static final int MAX_BYTES = 5 * 1024 * 1024;

	static final int MAX_ROWS = 50_000;

	/** Checks the file is UTF-8 text and decodes it, without a byte-order mark. */
	static String decode(byte[] bytes) {
		if (bytes.length > MAX_BYTES) {
			throw ApiException.badRequest("file_too_large", "Use a file of 5 MB or less, or split it into several.");
		}
		try {
			String text = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(ByteBuffer.wrap(bytes))
				.toString();
			return text.startsWith("﻿") ? text.substring(1) : text;
		}
		catch (CharacterCodingException ex) {
			throw ApiException.badRequest("not_utf8",
					"This file isn't UTF-8 text. In Excel, use Save As → \"CSV UTF-8 (Comma delimited)\".");
		}
	}

	static CsvFile parse(String text) {
		String firstLine = text.lines().findFirst().orElse("");
		// Spreadsheets set to many European locales separate with semicolons.
		char delimiter = firstLine.indexOf(';') >= 0 && firstLine.indexOf(',') < 0 ? ';' : ',';
		CSVFormat format = CSVFormat.DEFAULT.builder()
			.setDelimiter(delimiter)
			.setIgnoreEmptyLines(true)
			.setTrim(true)
			.get();
		List<String> headers = null;
		List<List<String>> rows = new ArrayList<>();
		try (var parser = format.parse(new StringReader(text))) {
			for (CSVRecord record : parser) {
				List<String> values = record.toList();
				if (headers == null) {
					headers = values.stream().map(String::strip).toList();
					continue;
				}
				if (values.stream().allMatch(String::isBlank)) {
					continue;
				}
				if (rows.size() >= MAX_ROWS) {
					throw ApiException.badRequest("too_many_rows",
							"Use at most 50,000 rows in one file, or split it into several.");
				}
				rows.add(values);
			}
		}
		catch (IOException | java.io.UncheckedIOException | IllegalStateException ex) {
			throw ApiException.badRequest("unreadable_csv",
					"This file couldn't be read as CSV. Check that quotes are paired and it was saved as CSV.");
		}
		if (headers == null || headers.stream().allMatch(String::isBlank)) {
			throw ApiException.badRequest("no_header", "The first row should name the columns, as in the template.");
		}
		if (headers.stream().filter(h -> !h.isBlank()).map(h -> h.toLowerCase(java.util.Locale.ROOT)).distinct().count()
				!= headers.stream().filter(h -> !h.isBlank()).count()) {
			throw ApiException.badRequest("duplicate_headers", "Two columns have the same name. Rename one of them.");
		}
		return new CsvFile(headers, rows);
	}

	/** The value in a named column of one row, or "" when the row is short. */
	String value(List<String> row, String header) {
		int index = headers.indexOf(header);
		return index < 0 || index >= row.size() ? "" : row.get(index);
	}
}
