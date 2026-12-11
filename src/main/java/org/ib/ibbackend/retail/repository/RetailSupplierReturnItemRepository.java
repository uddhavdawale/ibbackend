package org.ib.ibbackend.retail.repository;

import org.ib.ibbackend.retail.entity.RetailSupplierReturnItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;

public interface RetailSupplierReturnItemRepository extends JpaRepository<RetailSupplierReturnItem, Long> {
    @Query("select coalesce(sum(i.quantity), 0) from RetailSupplierReturnItem i " +
            "where i.purchaseOrderItem.id = :itemId")
    long sumQuantityByOrderItem(@Param("itemId") Long itemId);

    @Query("select coalesce(sum(i.creditAmount), 0) from RetailSupplierReturnItem i " +
            "where i.supplierReturn.purchaseOrder.id = :orderId")
    BigDecimal sumCreditsByOrder(@Param("orderId") Long orderId);
}
