package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacyPurchaseReceipt;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PharmacyPurchaseReceiptRepository extends JpaRepository<PharmacyPurchaseReceipt, Long> {
    Optional<PharmacyPurchaseReceipt> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);
    List<PharmacyPurchaseReceipt> findByTenantIdAndPurchaseOrderIdOrderByReceivedAtDesc(Long tenantId, Long orderId);
}
