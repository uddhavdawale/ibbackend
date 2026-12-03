package org.ib.ibbackend.pharmacy.entity;

import jakarta.persistence.*;

import java.time.LocalDate;

@Entity
@Table(name = "pharmacy_stock_transfer_items")
public class PharmacyStockTransferItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "transfer_id", nullable = false)
    private PharmacyStockTransfer transfer;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_batch_id", nullable = false)
    private PharmacyBatch sourceBatch;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "destination_batch_id")
    private PharmacyBatch destinationBatch;

    @Column(name = "source_tenant_id", nullable = false)
    private Integer sourceTenantId;

    @Column(name = "destination_tenant_id", nullable = false)
    private Integer destinationTenantId;

    @Column(name = "product_sku", nullable = false, length = 255)
    private String productSku;

    @Column(name = "product_name", nullable = false, length = 255)
    private String productName;

    @Column(name = "product_set_size", nullable = false, length = 100)
    private String productSetSize;

    @Column(name = "batch_number", nullable = false, length = 100)
    private String batchNumber;

    @Column(name = "expiry_date")
    private LocalDate expiryDate;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "received_quantity", nullable = false)
    private Integer receivedQuantity = 0;

    @Column(name = "discrepancy_reason", length = 300)
    private String discrepancyReason;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public PharmacyStockTransfer getTransfer() { return transfer; }
    public void setTransfer(PharmacyStockTransfer transfer) { this.transfer = transfer; }
    public PharmacyBatch getSourceBatch() { return sourceBatch; }
    public void setSourceBatch(PharmacyBatch sourceBatch) { this.sourceBatch = sourceBatch; }
    public PharmacyBatch getDestinationBatch() { return destinationBatch; }
    public void setDestinationBatch(PharmacyBatch destinationBatch) { this.destinationBatch = destinationBatch; }
    public Integer getSourceTenantId() { return sourceTenantId; }
    public void setSourceTenantId(Integer sourceTenantId) { this.sourceTenantId = sourceTenantId; }
    public Integer getDestinationTenantId() { return destinationTenantId; }
    public void setDestinationTenantId(Integer destinationTenantId) { this.destinationTenantId = destinationTenantId; }
    public String getProductSku() { return productSku; }
    public void setProductSku(String productSku) { this.productSku = productSku; }
    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }
    public String getProductSetSize() { return productSetSize; }
    public void setProductSetSize(String productSetSize) { this.productSetSize = productSetSize; }
    public String getBatchNumber() { return batchNumber; }
    public void setBatchNumber(String batchNumber) { this.batchNumber = batchNumber; }
    public LocalDate getExpiryDate() { return expiryDate; }
    public void setExpiryDate(LocalDate expiryDate) { this.expiryDate = expiryDate; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }
    public Integer getReceivedQuantity() { return receivedQuantity; }
    public void setReceivedQuantity(Integer receivedQuantity) { this.receivedQuantity = receivedQuantity; }
    public String getDiscrepancyReason() { return discrepancyReason; }
    public void setDiscrepancyReason(String discrepancyReason) { this.discrepancyReason = discrepancyReason; }
}
