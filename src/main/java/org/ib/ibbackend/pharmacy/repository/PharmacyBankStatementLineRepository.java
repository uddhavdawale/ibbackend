package org.ib.ibbackend.pharmacy.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.pharmacy.entity.PharmacyBankStatementLine;
import org.ib.ibbackend.pharmacy.entity.PharmacyBankStatementLine.Status;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PharmacyBankStatementLineRepository
        extends JpaRepository<PharmacyBankStatementLine, Long> {
    List<PharmacyBankStatementLine> findByStatementIdOrderByLineNumber(Long statementId);

    long countByStatementIdAndStatus(Long statementId, Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select l from PharmacyBankStatementLine l
            where l.id = :lineId and l.statement.id = :statementId
              and l.tenantId = :tenantId
            """)
    Optional<PharmacyBankStatementLine> findByIdAndStatementAndTenantForUpdate(
            @Param("lineId") Long lineId,
            @Param("statementId") Long statementId,
            @Param("tenantId") Long tenantId);
}
