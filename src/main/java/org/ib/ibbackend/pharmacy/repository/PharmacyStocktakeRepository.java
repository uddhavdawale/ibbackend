package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacyStocktake;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PharmacyStocktakeRepository extends JpaRepository<PharmacyStocktake, Long> {
    @EntityGraph(attributePaths = "items")
    Optional<PharmacyStocktake> findByTenantIdAndIdempotencyKey(Long tenantId, String idempotencyKey);
    Page<PharmacyStocktake> findByTenantId(Long tenantId, Pageable pageable);

    @EntityGraph(attributePaths = "items")
    Optional<PharmacyStocktake> findByIdAndTenantId(Long id, Long tenantId);
}
