package org.ib.ibbackend.pharmacy.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.pharmacy.entity.PharmacyRecallBatch;
import org.ib.ibbackend.pharmacy.entity.PharmacyRecallBatch.Status;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PharmacyRecallBatchRepository extends JpaRepository<PharmacyRecallBatch, Long> {
    boolean existsByTenantIdAndBatchIdAndStatus(Long tenantId, Long batchId, Status status);
    List<PharmacyRecallBatch> findByRecallIdOrderById(Long recallId);
    long countByRecallIdAndStatus(Long recallId, Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select rb from PharmacyRecallBatch rb
            where rb.id = :id and rb.recall.id = :recallId and rb.tenantId = :tenantId
            """)
    Optional<PharmacyRecallBatch> findByIdAndRecallAndTenantForUpdate(
            @Param("id") Long id, @Param("recallId") Long recallId,
            @Param("tenantId") Long tenantId);
}
