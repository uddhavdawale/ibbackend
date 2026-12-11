package org.ib.ibbackend.retail.repository;

import org.ib.ibbackend.retail.entity.RetailSupplierPayment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface RetailSupplierPaymentRepository extends JpaRepository<RetailSupplierPayment, Long> {
    Optional<RetailSupplierPayment> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);
    List<RetailSupplierPayment> findByTenantIdAndPurchaseOrderIdOrderByPaidAtDesc(
            Long tenantId, Long purchaseOrderId);

    @Query("select coalesce(sum(p.amount), 0) from RetailSupplierPayment p " +
            "where p.tenant.id = :tenantId and p.purchaseOrder.id = :orderId")
    BigDecimal sumPaymentsByOrder(@Param("tenantId") Long tenantId, @Param("orderId") Long orderId);
}
