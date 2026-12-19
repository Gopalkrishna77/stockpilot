package com.stockpilot.catalog;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.stockpilot.audit.AuditLog;
import com.stockpilot.identity.CurrentMember;
import com.stockpilot.identity.Permission;
import com.stockpilot.shared.ApiException;

/** Product categories. A category in use can be renamed but not deleted. */
@RestController
class CategoryController {

	static final UUID NO_ID = new UUID(0, 0);

	record CategoryRequest(
			@NotBlank(message = "Enter a name.") @Size(max = 60, message = "Use 60 characters or fewer.") String name) {
	}

	record CategoryView(UUID id, String name, long products) {
	}

	private final CategoryRepository categories;
	private final JdbcClient jdbc;
	private final AuditLog audit;

	CategoryController(CategoryRepository categories, JdbcClient jdbc, AuditLog audit) {
		this.categories = categories;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	@GetMapping("/api/v1/categories")
	List<CategoryView> list(CurrentMember member) {
		return jdbc.sql("""
				SELECT c.id, c.name, count(p.id) AS products
				FROM product_category c LEFT JOIN product p ON p.category_id = c.id AND p.archived_at IS NULL
				WHERE c.organization_id = :org
				GROUP BY c.id, c.name
				ORDER BY lower(c.name)
				""")
			.param("org", member.organizationId())
			.query((rs, n) -> new CategoryView(rs.getObject("id", UUID.class), rs.getString("name"),
					rs.getLong("products")))
			.list();
	}

	@PostMapping("/api/v1/categories")
	@ResponseStatus(HttpStatus.CREATED)
	@Transactional
	CategoryView create(CurrentMember member, @Valid @RequestBody CategoryRequest body) {
		member.require(Permission.EDIT_CATALOG);
		String name = checkedName(member, body.name(), NO_ID);
		Category category = categories.save(new Category(member.organizationId(), name));
		audit.record(member.organizationId(), member.userId(), "category.created", "category", category.getId(),
				Map.of("name", name));
		return new CategoryView(category.getId(), name, 0);
	}

	@PutMapping("/api/v1/categories/{id}")
	@Transactional
	CategoryView rename(CurrentMember member, @PathVariable UUID id, @Valid @RequestBody CategoryRequest body) {
		member.require(Permission.EDIT_CATALOG);
		Category category = find(member, id);
		String name = checkedName(member, body.name(), id);
		if (!name.equals(category.getName())) {
			audit.record(member.organizationId(), member.userId(), "category.renamed", "category", id,
					Map.of("from", category.getName(), "to", name));
			category.rename(name);
		}
		return new CategoryView(id, name, productCount(member, id, false));
	}

	@DeleteMapping("/api/v1/categories/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Transactional
	void delete(CurrentMember member, @PathVariable UUID id) {
		member.require(Permission.EDIT_CATALOG);
		Category category = find(member, id);
		if (productCount(member, id, true) > 0) {
			throw ApiException.conflict("category_in_use",
					"Products still use this category. Move them to another category first.");
		}
		audit.record(member.organizationId(), member.userId(), "category.deleted", "category", id,
				Map.of("name", category.getName()));
		categories.delete(category);
	}

	/** Products in a category; archived ones count only for the "in use" check. */
	private long productCount(CurrentMember member, UUID id, boolean includeArchived) {
		return jdbc.sql("""
				SELECT count(*) FROM product
				WHERE organization_id = :org AND category_id = :id AND (:all OR archived_at IS NULL)
				""")
			.param("org", member.organizationId())
			.param("id", id)
			.param("all", includeArchived)
			.query(Long.class)
			.single();
	}

	private Category find(CurrentMember member, UUID id) {
		return categories.findByIdAndOrganizationId(id, member.organizationId())
			.orElseThrow(() -> ApiException.notFound("Category"));
	}

	private String checkedName(CurrentMember member, String name, UUID except) {
		String clean = name.strip();
		if (categories.nameTaken(member.organizationId(), clean, except)) {
			throw ApiException.field(HttpStatus.CONFLICT, "category_exists", "name", "There is already a category with this name.");
		}
		return clean;
	}
}
