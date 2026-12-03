package org.ib.ibbackend.pharmacy.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.pharmacy.entity.PharmacyExpiryAction;
import org.ib.ibbackend.pharmacy.entity.PharmacyExpiryActionStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.time.LocalDate;
import java.util.Optional;

public interface PharmacyExpiryActionRepository extends JpaRepository<PharmacyExpiryAction, Long> {
    boolean existsByTenantIdAndBatchIdAndStatusIn(Long tenantId, Long batchId,
                                                  Collection<PharmacyExpiryActionStatus> statuses);

    @EntityGraph(attributePaths = {"batch", "batch.product", "assignedUser"})
    @Query(value = """
            select a from PharmacyExpiryAction a
            where a.tenant.id = :tenantId
              and (:hasStatus = false or a.status = :status)
              and (:hasAssignee = false or a.assignedUser.id = :assignedUserId)
              and (:dueFrom is null or a.dueDate >= :dueFrom)
              and (:dueTo is null or a.dueDate <= :dueTo)
            """,
            countQuery = """
            select count(a) from PharmacyExpiryAction a
            where a.tenant.id = :tenantId
              and (:hasStatus = false or a.status = :status)
              and (:hasAssignee = false or a.assignedUser.id = :assignedUserId)
              and (:dueFrom is null or a.dueDate >= :dueFrom)
              and (:dueTo is null or a.dueDate <= :dueTo)
            """)
    Page<PharmacyExpiryAction> searchTenantActions(@Param("tenantId") Long tenantId,
                                                  @Param("status") PharmacyExpiryActionStatus status,
                                                  @Param("hasStatus") boolean hasStatus,
                                                  @Param("assignedUserId") Long assignedUserId,
                                                  @Param("hasAssignee") boolean hasAssignee,
                                                  @Param("dueFrom") java.time.LocalDate dueFrom,
                                                  @Param("dueTo") java.time.LocalDate dueTo,
                                                  Pageable pageable);

    @EntityGraph(attributePaths = {"batch", "batch.product", "assignedUser"})
    Optional<PharmacyExpiryAction> findByIdAndTenantId(Long id, Long tenantId);

    @EntityGraph(attributePaths = {"batch", "batch.product", "assignedUser"})
    @Query("""
            select a from PharmacyExpiryAction a
            where a.tenant.id = :tenantId
              and a.status in :activeStatuses
              and a.dueDate <= :dueThrough
            """)
    Page<PharmacyExpiryAction> findDueReminderActions(@Param("tenantId") Long tenantId,
                                                     @Param("activeStatuses") java.util.Collection<PharmacyExpiryActionStatus> activeStatuses,
                                                     @Param("dueThrough") LocalDate dueThrough,
                                                     Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PharmacyExpiryAction a where a.id = :id and a.tenant.id = :tenantId")
    Optional<PharmacyExpiryAction> findByIdAndTenantIdForUpdate(@Param("id") Long id,
                                                                @Param("tenantId") Long tenantId);
}
