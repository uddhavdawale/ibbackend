package org.ib.ibbackend.pharmacy.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "pharmacy_purchase_receipt_items")
public class PharmacyPurchaseReceiptItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receipt_id", nullable = false)
    private PharmacyPurchaseReceipt receipt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_order_item_id", nullable = false)
    private PharmacyPurchaseOrderItem purchaseOrderItem;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false)
    private PharmacyBatch batch;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "inventory_quantity", nullable = false)
    private Integer inventoryQuantity = 0;

    public Long getId() { return id; }
    public PharmacyPurchaseReceipt getReceipt() { return receipt; }
    public void setReceipt(PharmacyPurchaseReceipt receipt) { this.receipt = receipt; }
    public PharmacyPurchaseOrderItem getPurchaseOrderItem() { return purchaseOrderItem; }
    public void setPurchaseOrderItem(PharmacyPurchaseOrderItem purchaseOrderItem) { this.purchaseOrderItem = purchaseOrderItem; }
    public PharmacyBatch getBatch() { return batch; }
    public void setBatch(PharmacyBatch batch) { this.batch = batch; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }
    public Integer getInventoryQuantity() { return inventoryQuantity; }
    public void setInventoryQuantity(Integer inventoryQuantity) { this.inventoryQuantity = inventoryQuantity; }
}
