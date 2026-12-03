package org.ib.ibbackend.pharmacy.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.pharmacy.entity.PharmacyBankStatement;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PharmacyBankStatementRepository extends JpaRepository<PharmacyBankStatement, Long> {
    Optional<PharmacyBankStatement> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);

    Optional<PharmacyBankStatement> findByIdAndTenantId(Long id, Long tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from PharmacyBankStatement s where s.id = :id and s.tenant.id = :tenantId")
    Optional<PharmacyBankStatement> findByIdAndTenantIdForUpdate(@Param("id") Long id,
                                                                 @Param("tenantId") Long tenantId);

    Page<PharmacyBankStatement> findByTenantId(Long tenantId, Pageable pageable);
}
