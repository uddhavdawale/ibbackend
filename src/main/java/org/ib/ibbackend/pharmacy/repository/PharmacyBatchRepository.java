package org.ib.ibbackend.pharmacy.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.pharmacy.entity.PharmacyBatch;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface PharmacyBatchRepository extends JpaRepository<PharmacyBatch, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select b from PharmacyBatch b
            where b.tenant.id = :tenantId and b.product.id = :productId
              and b.availableQuantity > 0 and b.saleable = true
              and (b.expiryDate is null or b.expiryDate >= :today)
            order by case when b.expiryDate is null then 1 else 0 end,
                     b.expiryDate, b.receivedAt, b.id
            """)
    List<PharmacyBatch> findSaleableForUpdate(@Param("tenantId") Long tenantId,
                                               @Param("productId") Long productId,
                                               @Param("today") LocalDate today);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select b from PharmacyBatch b
            where b.tenant.id = :tenantId and b.product.id = :productId
              and b.availableQuantity > 0
            order by case when b.expiryDate is null then 0 else 1 end,
                     b.expiryDate, b.receivedAt, b.id
            """)
    List<PharmacyBatch> findStockForUpdate(@Param("tenantId") Long tenantId,
                                            @Param("productId") Long productId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from PharmacyBatch b where b.id = :id and b.tenant.id = :tenantId")
    Optional<PharmacyBatch> findByIdAndTenantIdForUpdate(@Param("id") Long id,
                                                          @Param("tenantId") Long tenantId);

    Optional<PharmacyBatch> findByIdAndTenantId(Long id, Long tenantId);

    Optional<PharmacyBatch> findByTenantIdAndProductIdAndBatchNumber(Long tenantId,
                                                                       Long productId,
                                                                       String batchNumber);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select b from PharmacyBatch b
            where b.tenant.id = :tenantId and b.product.id = :productId
              and b.batchNumber = :batchNumber
            """)
    Optional<PharmacyBatch> findByTenantProductAndBatchNumberForUpdate(
            @Param("tenantId") Long tenantId,
            @Param("productId") Long productId,
            @Param("batchNumber") String batchNumber);

    @Query("""
            select b from PharmacyBatch b
            where b.tenant.id = :tenantId
              and (:hasProductId = false or b.product.id = :productId)
              and (:includeEmpty = true or b.availableQuantity > 0)
              and (:hasExpiryBefore = false or b.expiryDate <= :expiryBefore)
            """)
    Page<PharmacyBatch> searchTenantBatches(@Param("tenantId") Long tenantId,
                                            @Param("productId") Long productId,
                                            @Param("hasProductId") boolean hasProductId,
                                            @Param("includeEmpty") boolean includeEmpty,
                                            @Param("expiryBefore") LocalDate expiryBefore,
                                            @Param("hasExpiryBefore") boolean hasExpiryBefore,
                                            Pageable pageable);

    @EntityGraph(attributePaths = "product")
    @Query("""
            select b from PharmacyBatch b
            where b.tenant.id = :tenantId and b.availableQuantity > 0 and b.saleable = true
              and b.expiryDate is not null
              and b.expiryDate >= :today and b.expiryDate <= :expiryThrough
            """)
    Page<PharmacyBatch> searchExpiryReviewCandidates(@Param("tenantId") Long tenantId,
                                                     @Param("today") LocalDate today,
                                                     @Param("expiryThrough") LocalDate expiryThrough,
                                                     Pageable pageable);

    List<PharmacyBatch> findByTenantIdAndProductIdOrderById(Long tenantId, Long productId);
    boolean existsByTenantIdAndProductId(Long tenantId, Long productId);

    @Query("select coalesce(sum(b.availableQuantity), 0) from PharmacyBatch b " +
            "where b.tenant.id = :tenantId and b.product.id = :productId")
    long sumQuantityByTenantAndProduct(@Param("tenantId") Long tenantId,
                                       @Param("productId") Long productId);

    @Query("""
            select count(b) from PharmacyBatch b
            where b.tenant.id = :tenantId and b.availableQuantity > 0
              and b.expiryDate < :today
            """)
    long countExpiredStock(@Param("tenantId") Long tenantId, @Param("today") LocalDate today);

    @Query("""
            select count(b) from PharmacyBatch b
            where b.tenant.id = :tenantId and b.availableQuantity > 0
              and b.expiryDate >= :today and b.expiryDate <= :expiryThrough
            """)
    long countExpiringStock(@Param("tenantId") Long tenantId,
                            @Param("today") LocalDate today,
                            @Param("expiryThrough") LocalDate expiryThrough);
}
