package org.ib.ibbackend.retail.entity;

import jakarta.persistence.*;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "retail_purchase_receipts")
public class RetailPurchaseReceipt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tenant_id", nullable = false)
    private Tenant tenant;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_order_id", nullable = false)
    private RetailPurchaseOrder purchaseOrder;

    @Column(name = "grn_number", nullable = false, length = 80)
    private String grnNumber;

    @Column(name = "supplier_delivery_reference", length = 120)
    private String supplierDeliveryReference;

    @Column(name = "idempotency_key", nullable = false, length = 120)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "received_by")
    private User receivedBy;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt = Instant.now();

    @OneToMany(mappedBy = "receipt", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RetailPurchaseReceiptItem> items = new ArrayList<>();

    public void addItem(RetailPurchaseReceiptItem item) {
        items.add(item);
        item.setReceipt(this);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public void setTenant(Tenant tenant) { this.tenant = tenant; }
    public RetailPurchaseOrder getPurchaseOrder() { return purchaseOrder; }
    public void setPurchaseOrder(RetailPurchaseOrder purchaseOrder) { this.purchaseOrder = purchaseOrder; }
    public String getGrnNumber() { return grnNumber; }
    public void setGrnNumber(String grnNumber) { this.grnNumber = grnNumber; }
    public String getSupplierDeliveryReference() { return supplierDeliveryReference; }
    public void setSupplierDeliveryReference(String reference) { this.supplierDeliveryReference = reference; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public void setRequestHash(String requestHash) { this.requestHash = requestHash; }
    public void setReceivedBy(User receivedBy) { this.receivedBy = receivedBy; }
    public Instant getReceivedAt() { return receivedAt; }
    public List<RetailPurchaseReceiptItem> getItems() { return items; }
}
