package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacySupplierPayment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

public interface PharmacySupplierPaymentRepository extends JpaRepository<PharmacySupplierPayment, Long> {
    Optional<PharmacySupplierPayment> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);

    @Query("select coalesce(sum(p.amount), 0) from PharmacySupplierPayment p " +
            "where p.tenant.id = :tenantId and p.purchaseOrder.id = :orderId")
    BigDecimal sumPaymentsByOrder(@Param("tenantId") Long tenantId, @Param("orderId") Long orderId);

    @Query("select coalesce(sum(p.amount), 0) from PharmacySupplierPayment p " +
            "where p.tenant.id = :tenantId and p.purchaseOrder.supplier.id = :supplierId")
    BigDecimal sumPaymentsBySupplier(@Param("tenantId") Long tenantId,
                                     @Param("supplierId") Long supplierId);

    List<PharmacySupplierPayment> findByTenantIdAndPurchaseOrderIdOrderByPaidAtDesc(Long tenantId, Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PharmacySupplierPayment p where p.id = :paymentId and p.tenant.id = :tenantId")
    Optional<PharmacySupplierPayment> findByIdAndTenantIdForUpdate(
            @Param("paymentId") Long paymentId,
            @Param("tenantId") Long tenantId);
}
