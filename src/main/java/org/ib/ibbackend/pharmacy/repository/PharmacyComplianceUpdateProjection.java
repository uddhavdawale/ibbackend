package org.ib.ibbackend.pharmacy.repository;

import java.time.Instant;

public interface PharmacyComplianceUpdateProjection {
    Long getId();
    String getSourceKey();
    String getAlertType();
    String getContentHash();
    String getReviewGuidance();
    Instant getDetectedAt();
    String getReviewStatus();
    String getReviewNote();
    Instant getReviewedAt();
}
