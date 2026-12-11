package org.ib.ibbackend.retail.repository;

import org.ib.ibbackend.retail.entity.RetailSupplierReturn;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RetailSupplierReturnRepository extends JpaRepository<RetailSupplierReturn, Long> {
    Optional<RetailSupplierReturn> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);
    boolean existsByTenantIdAndCreditNoteNumber(Long tenantId, String creditNoteNumber);
    List<RetailSupplierReturn> findByTenantIdAndPurchaseOrderIdOrderByCreatedAtDesc(
            Long tenantId, Long purchaseOrderId);
}
