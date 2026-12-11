package org.ib.ibbackend.retail.repository;

import org.ib.ibbackend.retail.entity.RetailPurchaseReceipt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RetailPurchaseReceiptRepository extends JpaRepository<RetailPurchaseReceipt, Long> {
    Optional<RetailPurchaseReceipt> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);
    List<RetailPurchaseReceipt> findByTenantIdAndPurchaseOrderIdOrderByReceivedAtDesc(
            Long tenantId, Long purchaseOrderId);
}
