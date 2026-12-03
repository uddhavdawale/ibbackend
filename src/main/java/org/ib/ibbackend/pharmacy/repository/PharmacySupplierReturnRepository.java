package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacySupplierReturn;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PharmacySupplierReturnRepository extends JpaRepository<PharmacySupplierReturn, Long> {
    Optional<PharmacySupplierReturn> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);
    boolean existsByTenantIdAndCreditNoteNumber(Long tenantId, String creditNoteNumber);
    List<PharmacySupplierReturn> findByTenantIdAndPurchaseOrderIdOrderByCreatedAtDesc(Long tenantId, Long orderId);
}
