package org.ib.ibbackend.retail.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.retail.entity.RetailPurchaseOrder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface RetailPurchaseOrderRepository extends JpaRepository<RetailPurchaseOrder, Long> {
    boolean existsByTenantIdAndPurchaseOrderNumber(Long tenantId, String purchaseOrderNumber);
    boolean existsByTenantIdAndSupplierIdAndSupplierInvoiceNumber(
            Long tenantId, Long supplierId, String supplierInvoiceNumber);
    Optional<RetailPurchaseOrder> findByIdAndTenantId(Long id, Long tenantId);
    Page<RetailPurchaseOrder> findByTenantId(Long tenantId, Pageable pageable);
    Page<RetailPurchaseOrder> findByTenantIdAndSupplierId(Long tenantId, Long supplierId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from RetailPurchaseOrder o where o.id = :id and o.tenant.id = :tenantId")
    Optional<RetailPurchaseOrder> findByIdAndTenantIdForUpdate(
            @Param("id") Long id, @Param("tenantId") Long tenantId);
}
