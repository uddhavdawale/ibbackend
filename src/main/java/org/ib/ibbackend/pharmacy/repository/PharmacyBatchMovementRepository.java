package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacyBatchMovement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.time.Instant;

public interface PharmacyBatchMovementRepository extends JpaRepository<PharmacyBatchMovement, Long> {

    java.util.Optional<PharmacyBatchMovement> findByTenantIdAndIdempotencyKey(Long tenantId,
                                                                                String idempotencyKey);

    @Query("""
            select m from PharmacyBatchMovement m
            where m.tenant.id = :tenantId
              and m.movementType = 'RETURN' and m.referenceType = 'RETURN_ORDER'
              and m.batch.legacyBatch = true and m.batch.saleable = false
              and m.batch.availableQuantity > 0
            """)
    Page<PharmacyBatchMovement> searchHeldCustomerReturnBatches(
            @Param("tenantId") Long tenantId, Pageable pageable);

    @Query("""
            select count(m) > 0 from PharmacyBatchMovement m
            where m.tenant.id = :tenantId and m.batch.id = :batchId
              and m.movementType = 'RETURN' and m.referenceType = 'RETURN_ORDER'
            """)
    boolean existsCustomerReturnMovementForBatch(@Param("tenantId") Long tenantId,
                                                  @Param("batchId") Long batchId);

    @Query("""
            select m from PharmacyBatchMovement m
            where m.tenant.id = :tenantId and m.batch.id = :batchId
              and m.movementType = 'CUSTOMER_RETURN_RELEASE_OUT'
            order by m.id
            """)
    List<PharmacyBatchMovement> findCustomerReturnReleasesForBatch(@Param("tenantId") Long tenantId,
                                                                    @Param("batchId") Long batchId);

    @Query("""
            select m from PharmacyBatchMovement m
            where m.tenant.id = :tenantId and m.referenceType = :referenceType
              and m.referenceId = :referenceId and m.movementType = 'SALE'
            order by m.id
            """)
    List<PharmacyBatchMovement> findSaleAllocations(@Param("tenantId") Long tenantId,
                                                     @Param("referenceType") String referenceType,
                                                     @Param("referenceId") String referenceId);

    @Query("""
            select m from PharmacyBatchMovement m
            where m.tenant.id = :tenantId and m.referenceType = :referenceType
              and m.referenceId = :referenceId and m.movementType = 'SALE_CANCEL'
              and m.product.id = :productId
            order by m.id
            """)
    List<PharmacyBatchMovement> findSaleRestorations(@Param("tenantId") Long tenantId,
                                                      @Param("referenceType") String referenceType,
                                                      @Param("referenceId") String referenceId,
                                                      @Param("productId") Long productId);

    @Query("""
            select m from PharmacyBatchMovement m
            where m.tenant.id = :tenantId
              and (:hasProductId = false or m.product.id = :productId)
              and (:hasFromTime = false or m.createdAt >= :fromTime)
              and (:hasToTime = false or m.createdAt < :toTime)
            """)
    Page<PharmacyBatchMovement> searchTenantMovements(@Param("tenantId") Long tenantId,
                                                      @Param("productId") Long productId,
                                                      @Param("hasProductId") boolean hasProductId,
                                                      @Param("fromTime") Instant fromTime,
                                                      @Param("hasFromTime") boolean hasFromTime,
                                                      @Param("toTime") Instant toTime,
                                                      @Param("hasToTime") boolean hasToTime,
                                                      Pageable pageable);

    @Query("""
            select m from PharmacyBatchMovement m
            where m.tenant.id = :tenantId and m.movementType = 'WRITE_OFF'
              and (:hasProductId = false or m.product.id = :productId)
              and (:hasFromTime = false or m.createdAt >= :fromTime)
              and (:hasToTime = false or m.createdAt < :toTime)
            """)
    Page<PharmacyBatchMovement> searchTenantWriteOffs(@Param("tenantId") Long tenantId,
                                                     @Param("productId") Long productId,
                                                     @Param("hasProductId") boolean hasProductId,
                                                     @Param("fromTime") Instant fromTime,
                                                     @Param("hasFromTime") boolean hasFromTime,
                                                     @Param("toTime") Instant toTime,
                                                     @Param("hasToTime") boolean hasToTime,
                                                     Pageable pageable);

    @Query("""
            select m from PharmacyBatchMovement m
            where m.tenant.id = :tenantId and m.movementType = 'WRITE_OFF'
              and m.referenceType = 'EXPIRED_BATCH_DISPOSAL'
              and (:hasProductId = false or m.product.id = :productId)
              and (:hasFromTime = false or m.createdAt >= :fromTime)
              and (:hasToTime = false or m.createdAt < :toTime)
            """)
    Page<PharmacyBatchMovement> searchTenantExpiredDisposals(
            @Param("tenantId") Long tenantId,
            @Param("productId") Long productId,
            @Param("hasProductId") boolean hasProductId,
            @Param("fromTime") Instant fromTime,
            @Param("hasFromTime") boolean hasFromTime,
            @Param("toTime") Instant toTime,
            @Param("hasToTime") boolean hasToTime,
            Pageable pageable);
}
