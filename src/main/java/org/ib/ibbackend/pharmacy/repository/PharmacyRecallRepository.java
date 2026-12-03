package org.ib.ibbackend.pharmacy.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.pharmacy.entity.PharmacyRecall;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PharmacyRecallRepository extends JpaRepository<PharmacyRecall, Long> {
    boolean existsByTenantIdAndRecallReference(Long tenantId, String recallReference);
    Optional<PharmacyRecall> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);
    Optional<PharmacyRecall> findByIdAndTenantId(Long id, Long tenantId);
    Page<PharmacyRecall> findByTenantId(Long tenantId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from PharmacyRecall r where r.id = :id and r.tenant.id = :tenantId")
    Optional<PharmacyRecall> findByIdAndTenantIdForUpdate(@Param("id") Long id,
                                                          @Param("tenantId") Long tenantId);
}
