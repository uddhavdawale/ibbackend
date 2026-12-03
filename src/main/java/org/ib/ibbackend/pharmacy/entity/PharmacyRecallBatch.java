package org.ib.ibbackend.pharmacy.entity;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "pharmacy_product_recall_batches")
public class PharmacyRecallBatch {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recall_id", nullable = false)
    private PharmacyRecall recall;

    @Column(name = "tenant_id", nullable = false)
    private Integer tenantId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false)
    private PharmacyBatch batch;

    @Column(name = "quantity_at_hold", nullable = false)
    private Integer quantityAtHold;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.HELD;

    @Column(name = "resolved_by")
    private Long resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    public enum Status { HELD, RELEASED, DEPLETED }

    public Long getId() { return id; }
    public PharmacyRecall getRecall() { return recall; }
    public void setRecall(PharmacyRecall recall) { this.recall = recall; }
    public Integer getTenantId() { return tenantId; }
    public void setTenantId(Integer tenantId) { this.tenantId = tenantId; }
    public PharmacyBatch getBatch() { return batch; }
    public void setBatch(PharmacyBatch batch) { this.batch = batch; }
    public Integer getQuantityAtHold() { return quantityAtHold; }
    public void setQuantityAtHold(Integer quantityAtHold) { this.quantityAtHold = quantityAtHold; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public Long getResolvedBy() { return resolvedBy; }
    public void setResolvedBy(Long resolvedBy) { this.resolvedBy = resolvedBy; }
    public Instant getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(Instant resolvedAt) { this.resolvedAt = resolvedAt; }
}
