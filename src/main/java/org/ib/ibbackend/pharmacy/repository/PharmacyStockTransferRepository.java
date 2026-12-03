package org.ib.ibbackend.pharmacy.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.pharmacy.entity.PharmacyStockTransfer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PharmacyStockTransferRepository extends JpaRepository<PharmacyStockTransfer, Long> {
    Optional<PharmacyStockTransfer> findBySourceTenantIdAndIdempotencyKey(Long sourceTenantId,
                                                                          String idempotencyKey);

    @EntityGraph(attributePaths = {"items", "items.sourceBatch", "items.destinationBatch"})
    @Query("""
            select distinct t from PharmacyStockTransfer t
            where t.id = :id
              and (t.sourceTenant.id = :tenantId or t.destinationTenant.id = :tenantId)
            """)
    Optional<PharmacyStockTransfer> findByIdAndParticipatingTenant(
            @Param("id") Long id, @Param("tenantId") Long tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select t from PharmacyStockTransfer t
            where t.id = :id
              and (t.sourceTenant.id = :tenantId or t.destinationTenant.id = :tenantId)
            """)
    Optional<PharmacyStockTransfer> findByIdAndParticipatingTenantForUpdate(
            @Param("id") Long id, @Param("tenantId") Long tenantId);

    @Query("""
            select t from PharmacyStockTransfer t
            where t.sourceTenant.id = :tenantId or t.destinationTenant.id = :tenantId
            """)
    Page<PharmacyStockTransfer> findByParticipatingTenant(@Param("tenantId") Long tenantId,
                                                          Pageable pageable);
}
