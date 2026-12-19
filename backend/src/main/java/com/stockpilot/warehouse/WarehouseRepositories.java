package com.stockpilot.warehouse;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface WarehouseRepository extends JpaRepository<Warehouse, UUID> {

	Optional<Warehouse> findByIdAndOrganizationId(UUID id, UUID organizationId);

	@Query("select w from Warehouse w where w.organizationId = :org order by w.archivedAt nulls first, w.code")
	List<Warehouse> findAllInOrganization(UUID org);

	@Query("select count(w) > 0 from Warehouse w where w.organizationId = :org and w.code = :code and w.id <> :except")
	boolean codeTaken(UUID org, String code, UUID except);
}

interface LocationRepository extends JpaRepository<Location, UUID> {

	Optional<Location> findByIdAndWarehouseIdAndOrganizationId(UUID id, UUID warehouseId, UUID organizationId);

	List<Location> findByWarehouseIdOrderByCodeAsc(UUID warehouseId);

	@Query("select count(l) > 0 from Location l where l.warehouseId = :warehouse and l.code = :code and l.id <> :except")
	boolean codeTaken(UUID warehouse, String code, UUID except);
}
