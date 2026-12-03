package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceReview;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PharmacyComplianceReviewRepository extends JpaRepository<PharmacyComplianceReview, Long> {
    List<PharmacyComplianceReview> findAllByTenantIdAndAlert_IdOrderByIdDesc(
            Integer tenantId, Long alertId);

    Optional<PharmacyComplianceReview> findFirstByTenantIdAndAlert_IdOrderByIdDesc(
            Integer tenantId, Long alertId);
}
