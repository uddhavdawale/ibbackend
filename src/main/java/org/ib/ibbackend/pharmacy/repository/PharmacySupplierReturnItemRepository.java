package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacySupplierReturnItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;

public interface PharmacySupplierReturnItemRepository extends JpaRepository<PharmacySupplierReturnItem, Long> {
    @Query("select coalesce(sum(i.quantity), 0) from PharmacySupplierReturnItem i " +
            "where i.purchaseOrderItem.id = :itemId and i.batch.id = :batchId")
    long sumQuantityByOrderItemAndBatch(@Param("itemId") Long itemId, @Param("batchId") Long batchId);

    @Query("select coalesce(sum(i.creditAmount), 0) from PharmacySupplierReturnItem i " +
            "where i.supplierReturn.tenant.id = :tenantId and i.supplierReturn.purchaseOrder.id = :orderId")
    BigDecimal sumCreditsByOrder(@Param("tenantId") Long tenantId, @Param("orderId") Long orderId);

    @Query("select coalesce(sum(i.creditAmount), 0) from PharmacySupplierReturnItem i " +
            "where i.supplierReturn.tenant.id = :tenantId and i.supplierReturn.purchaseOrder.supplier.id = :supplierId")
    BigDecimal sumCreditsBySupplier(@Param("tenantId") Long tenantId,
                                    @Param("supplierId") Long supplierId);
}
