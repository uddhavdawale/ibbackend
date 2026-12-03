package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacyPurchaseOrderItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PharmacyPurchaseOrderItemRepository extends JpaRepository<PharmacyPurchaseOrderItem, Long> {
    List<PharmacyPurchaseOrderItem> findByPurchaseOrderIdOrderById(Long purchaseOrderId);
    Optional<PharmacyPurchaseOrderItem> findByIdAndPurchaseOrderId(Long id, Long purchaseOrderId);
}
