package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacyPurchaseReceiptItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PharmacyPurchaseReceiptItemRepository extends JpaRepository<PharmacyPurchaseReceiptItem, Long> {
    @Query("select coalesce(sum(i.inventoryQuantity), 0) from PharmacyPurchaseReceiptItem i " +
            "where i.purchaseOrderItem.id = :itemId and i.batch.id = :batchId")
    long sumInventoryQuantityByOrderItemAndBatch(@Param("itemId") Long itemId, @Param("batchId") Long batchId);
}
