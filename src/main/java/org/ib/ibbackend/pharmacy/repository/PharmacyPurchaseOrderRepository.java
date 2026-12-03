package org.ib.ibbackend.pharmacy.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.pharmacy.entity.PharmacyPurchaseOrder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Optional;

public interface PharmacyPurchaseOrderRepository extends JpaRepository<PharmacyPurchaseOrder, Long> {
    boolean existsByTenantIdAndPurchaseOrderNumber(Long tenantId, String purchaseOrderNumber);
    boolean existsByTenantIdAndSupplierIdAndSupplierInvoiceNumber(
            Long tenantId, Long supplierId, String supplierInvoiceNumber);
    Page<PharmacyPurchaseOrder> findByTenantId(Long tenantId, Pageable pageable);
    Page<PharmacyPurchaseOrder> findByTenantIdAndSupplierId(Long tenantId, Long supplierId, Pageable pageable);
    Optional<PharmacyPurchaseOrder> findByIdAndTenantId(Long id, Long tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PharmacyPurchaseOrder o where o.id = :id and o.tenant.id = :tenantId")
    Optional<PharmacyPurchaseOrder> findByIdAndTenantIdForUpdate(
            @Param("id") Long id, @Param("tenantId") Long tenantId);

    @Query("select coalesce(sum(o.invoiceAmount), 0) from PharmacyPurchaseOrder o " +
            "where o.tenant.id = :tenantId and o.supplier.id = :supplierId")
    BigDecimal sumInvoicedBySupplier(@Param("tenantId") Long tenantId,
                                     @Param("supplierId") Long supplierId);
}
