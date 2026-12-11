package org.ib.ibbackend.retail.repository;

import org.ib.ibbackend.retail.entity.RetailSupplier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface RetailSupplierRepository extends JpaRepository<RetailSupplier, Long> {
    Page<RetailSupplier> findByTenantId(Long tenantId, Pageable pageable);
    Optional<RetailSupplier> findByIdAndTenantId(Long id, Long tenantId);
    boolean existsByTenantIdAndGstin(Long tenantId, String gstin);
    boolean existsByTenantIdAndGstinAndIdNot(Long tenantId, String gstin, Long id);
}
