package org.ib.ibbackend.retail.entity;

import jakarta.persistence.*;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "retail_supplier_ledger_entries")
public class RetailSupplierLedgerEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false)
    private Tenant tenant;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_id", nullable = false)
    private RetailSupplier supplier;

    @Column(name = "entry_type", nullable = false, length = 24)
    private String entryType;

    @Column(name = "transaction_date", nullable = false)
    private LocalDate transactionDate;

    @Column(name = "balance_delta", nullable = false, precision = 12, scale = 2)
    private BigDecimal balanceDelta;

    @Column(nullable = false, length = 500)
    private String description;

    @Column(name = "source_type", nullable = false, length = 32)
    private String sourceType;

    @Column(name = "source_id", nullable = false)
    private Long sourceId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public Long getId() { return id; }
    public void setTenant(Tenant tenant) { this.tenant = tenant; }
    public void setSupplier(RetailSupplier supplier) { this.supplier = supplier; }
    public String getEntryType() { return entryType; }
    public void setEntryType(String entryType) { this.entryType = entryType; }
    public LocalDate getTransactionDate() { return transactionDate; }
    public void setTransactionDate(LocalDate date) { this.transactionDate = date; }
    public BigDecimal getBalanceDelta() { return balanceDelta; }
    public void setBalanceDelta(BigDecimal delta) { this.balanceDelta = delta; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }
    public Long getSourceId() { return sourceId; }
    public void setSourceId(Long sourceId) { this.sourceId = sourceId; }
    public void setCreatedBy(User createdBy) { this.createdBy = createdBy; }
    public Instant getCreatedAt() { return createdAt; }
}
