package com.stockpilot.catalog;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface CategoryRepository extends JpaRepository<Category, UUID> {

	Optional<Category> findByIdAndOrganizationId(UUID id, UUID organizationId);

	List<Category> findByOrganizationIdOrderByNameAsc(UUID organizationId);

	@Query("select count(c) > 0 from Category c where c.organizationId = :org and lower(c.name) = lower(:name) and c.id <> :except")
	boolean nameTaken(UUID org, String name, UUID except);
}

interface ProductRepository extends JpaRepository<Product, UUID> {

	Optional<Product> findByIdAndOrganizationId(UUID id, UUID organizationId);

	@Query("select count(p) > 0 from Product p where p.organizationId = :org and lower(p.sku) = lower(:sku) and p.id <> :except")
	boolean skuTaken(UUID org, String sku, UUID except);

	@Query("select count(p) > 0 from Product p where p.organizationId = :org and p.barcode = :barcode and p.id <> :except")
	boolean barcodeTaken(UUID org, String barcode, UUID except);

	long countByOrganizationIdAndCategoryId(UUID organizationId, UUID categoryId);

	@Query("""
			select p from Product p
			where p.organizationId = :org
			  and ((:archived = true and p.archivedAt is not null) or (:archived = false and p.archivedAt is null))
			  and (:filterCategory = false or p.categoryId = :categoryId)
			  and (:pattern = '%%'
			       or lower(p.sku) like :pattern escape '\\'
			       or lower(p.name) like :pattern escape '\\'
			       or coalesce(p.barcode, '') like :pattern escape '\\')
			""")
	Page<Product> search(UUID org, boolean archived, boolean filterCategory, UUID categoryId, String pattern,
			Pageable pageable);
}

interface SupplierRepository extends JpaRepository<Supplier, UUID> {

	Optional<Supplier> findByIdAndOrganizationId(UUID id, UUID organizationId);

	@Query("select count(s) > 0 from Supplier s where s.organizationId = :org and lower(s.name) = lower(:name) and s.id <> :except")
	boolean nameTaken(UUID org, String name, UUID except);

	@Query("""
			select s from Supplier s
			where s.organizationId = :org
			  and ((:archived = true and s.archivedAt is not null) or (:archived = false and s.archivedAt is null))
			  and (:pattern = '%%'
			       or lower(s.name) like :pattern escape '\\'
			       or lower(coalesce(s.contactName, '')) like :pattern escape '\\'
			       or lower(coalesce(s.email, '')) like :pattern escape '\\')
			""")
	Page<Supplier> search(UUID org, boolean archived, String pattern, Pageable pageable);
}

interface SupplierProductRepository extends JpaRepository<SupplierProduct, UUID> {

	Optional<SupplierProduct> findBySupplierIdAndProductId(UUID supplierId, UUID productId);

	List<SupplierProduct> findByOrganizationIdAndProductIdAndPreferredTrue(UUID organizationId, UUID productId);
}
