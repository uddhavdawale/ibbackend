package org.ib.ibbackend.retail.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "retail_purchase_receipt_items")
public class RetailPurchaseReceiptItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "receipt_id", nullable = false)
    private RetailPurchaseReceipt receipt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_order_item_id", nullable = false)
    private RetailPurchaseOrderItem purchaseOrderItem;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "inventory_quantity", nullable = false)
    private Integer inventoryQuantity;

    public RetailPurchaseReceipt getReceipt() { return receipt; }
    public void setReceipt(RetailPurchaseReceipt receipt) { this.receipt = receipt; }
    public RetailPurchaseOrderItem getPurchaseOrderItem() { return purchaseOrderItem; }
    public void setPurchaseOrderItem(RetailPurchaseOrderItem item) { this.purchaseOrderItem = item; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }
    public Integer getInventoryQuantity() { return inventoryQuantity; }
    public void setInventoryQuantity(Integer inventoryQuantity) { this.inventoryQuantity = inventoryQuantity; }
}
