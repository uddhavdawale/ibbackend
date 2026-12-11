package org.ib.ibbackend.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.entity.PromotionOffer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PromotionOfferRepository extends JpaRepository<PromotionOffer, Long> {
    Page<PromotionOffer> findByTenantId(Integer tenantId, Pageable pageable);

    Optional<PromotionOffer> findByTenantIdAndId(Integer tenantId, Long id);

    Optional<PromotionOffer> findByTenantIdAndNormalizedCode(Integer tenantId, String normalizedCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT offer FROM PromotionOffer offer WHERE offer.tenantId = :tenantId AND offer.normalizedCode = :code")
    Optional<PromotionOffer> findByTenantAndCodeForUpdate(
            @Param("tenantId") Integer tenantId,
            @Param("code") String normalizedCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT offer FROM PromotionOffer offer WHERE offer.tenantId = :tenantId AND offer.id = :id")
    Optional<PromotionOffer> findByTenantAndIdForUpdate(
            @Param("tenantId") Integer tenantId,
            @Param("id") Long id);

    boolean existsByTenantIdAndNormalizedCode(Integer tenantId, String normalizedCode);
}
