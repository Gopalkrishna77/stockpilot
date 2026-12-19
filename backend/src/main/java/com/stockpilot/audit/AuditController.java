package com.stockpilot.audit;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.PageResponse;

@RestController
class AuditController {

	private static final int MAX_PAGE_SIZE = 100;

	private final AuditLog audit;

	AuditController(AuditLog audit) {
		this.audit = audit;
	}

	/** The organisation's history, or with {@code targetId} the history of one record. */
	@GetMapping("/api/v1/audit-events")
	PageResponse<AuditLog.Entry> list(CurrentMember member, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "25") int size, @RequestParam(required = false) UUID targetId) {
		member.require(Permission.VIEW_AUDIT_LOG);
		int safePage = Math.max(page, 0);
		int safeSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
		long total = audit.count(member.organizationId(), targetId);
		return new PageResponse<>(audit.page(member.organizationId(), targetId, safePage, safeSize), safePage,
				safeSize, total, (int) ((total + safeSize - 1) / safeSize));
	}
}
