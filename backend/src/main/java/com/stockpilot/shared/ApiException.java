package com.stockpilot.shared;

import org.springframework.http.HttpStatus;

/** An error the client can act on. Its message is shown to the user, so it must not leak internals. */
public class ApiException extends RuntimeException {

	private final HttpStatus status;
	private final String code;
	private final String field;

	public ApiException(HttpStatus status, String code, String message) {
		this(status, code, message, null);
	}

	private ApiException(HttpStatus status, String code, String message, String field) {
		super(message);
		this.status = status;
		this.code = code;
		this.field = field;
	}

	/** A problem with one field, shown next to that field in the form. */
	public static ApiException field(HttpStatus status, String code, String field, String message) {
		return new ApiException(status, code, message, field);
	}

	public String field() {
		return field;
	}

	public HttpStatus status() {
		return status;
	}

	public String code() {
		return code;
	}

	public static ApiException notFound(String what) {
		return new ApiException(HttpStatus.NOT_FOUND, "not_found", what + " was not found.");
	}

	public static ApiException forbidden() {
		return new ApiException(HttpStatus.FORBIDDEN, "forbidden", "Your role does not allow this action.");
	}

	public static ApiException conflict(String code, String message) {
		return new ApiException(HttpStatus.CONFLICT, code, message);
	}

	public static ApiException badRequest(String code, String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, code, message);
	}

	public static ApiException unauthorized(String code, String message) {
		return new ApiException(HttpStatus.UNAUTHORIZED, code, message);
	}

	public static ApiException tooManyRequests() {
		return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
				"Too many attempts. Wait a few minutes and try again.");
	}
}
