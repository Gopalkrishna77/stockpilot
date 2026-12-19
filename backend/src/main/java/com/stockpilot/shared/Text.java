package com.stockpilot.shared;

/** Small helpers for user-entered text. */
public final class Text {

	private Text() {
	}

	/** Trims, and turns an empty answer into null so "not given" is stored one way. */
	public static String clean(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.strip();
		return trimmed.isEmpty() ? null : trimmed;
	}

	/** Escapes the wildcards of a SQL LIKE pattern, so a search for "50%" means exactly that. */
	public static String likePattern(String query) {
		String escaped = query.strip().toLowerCase(java.util.Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%")
			.replace("_", "\\_");
		return "%" + escaped + "%";
	}
}
