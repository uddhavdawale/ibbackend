package org.ib.ibbackend.pharmacy.repository;

import jakarta.persistence.LockModeType;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceAlert;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PharmacyComplianceAlertRepository extends JpaRepository<PharmacyComplianceAlert, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM PharmacyComplianceAlert a WHERE a.id = :id")
    Optional<PharmacyComplianceAlert> findByIdForUpdate(@Param("id") Long id);

    @Query(value = """
            SELECT a.id AS "id",
                   a.source_key AS "sourceKey",
                   a.alert_type AS "alertType",
                   a.content_hash AS "contentHash",
                   a.review_guidance AS "reviewGuidance",
                   a.detected_at AS "detectedAt",
                   latest.review_status AS "reviewStatus",
                   latest.review_note AS "reviewNote",
                   latest.reviewed_at AS "reviewedAt"
            FROM pharmacy_compliance_alerts a
            LEFT JOIN LATERAL (
                SELECT r.review_status, r.review_note, r.reviewed_at
                FROM pharmacy_compliance_reviews r
                WHERE r.tenant_id = :tenantId AND r.alert_id = a.id
                ORDER BY r.id DESC
                LIMIT 1
            ) latest ON TRUE
            ORDER BY CASE
                         WHEN latest.review_status IS NULL
                           OR latest.review_status = 'ACTION_REQUIRED' THEN 0
                         ELSE 1
                     END,
                     a.detected_at DESC, a.id DESC
            """,
            countQuery = "SELECT COUNT(*) FROM pharmacy_compliance_alerts",
            nativeQuery = true)
    Page<PharmacyComplianceUpdateProjection> findUpdatesForTenant(
            @Param("tenantId") Integer tenantId, Pageable pageable);
}
