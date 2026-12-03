package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacySupplier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PharmacySupplierRepository extends JpaRepository<PharmacySupplier, Long> {
    Page<PharmacySupplier> findByTenantId(Long tenantId, Pageable pageable);
    Optional<PharmacySupplier> findByIdAndTenantId(Long id, Long tenantId);
    boolean existsByTenantIdAndGstin(Long tenantId, String gstin);
    boolean existsByTenantIdAndGstinAndIdNot(Long tenantId, String gstin, Long id);
}
