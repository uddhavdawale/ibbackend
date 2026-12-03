package org.ib.ibbackend.pharmacy.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "pharmacy_compliance_alerts")
public class PharmacyComplianceAlert {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_key", nullable = false)
    private PharmacyComplianceSourceState sourceState;

    @Enumerated(EnumType.STRING)
    @Column(name = "alert_type", nullable = false, length = 24)
    private Type type;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(name = "review_guidance", nullable = false, length = 1000)
    private String reviewGuidance;

    @Column(name = "detected_at", nullable = false)
    private Instant detectedAt;

    public enum Type { INITIAL_REVIEW, PAGE_CHANGED }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public PharmacyComplianceSourceState getSourceState() { return sourceState; }
    public void setSourceState(PharmacyComplianceSourceState sourceState) { this.sourceState = sourceState; }
    public Type getType() { return type; }
    public void setType(Type type) { this.type = type; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public String getReviewGuidance() { return reviewGuidance; }
    public void setReviewGuidance(String reviewGuidance) { this.reviewGuidance = reviewGuidance; }
    public Instant getDetectedAt() { return detectedAt; }
    public void setDetectedAt(Instant detectedAt) { this.detectedAt = detectedAt; }
}
