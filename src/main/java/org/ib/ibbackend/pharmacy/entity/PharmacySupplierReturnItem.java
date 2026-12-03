package org.ib.ibbackend.pharmacy.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;

@Entity
@Table(name = "pharmacy_supplier_return_items")
public class PharmacySupplierReturnItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_return_id", nullable = false)
    private PharmacySupplierReturn supplierReturn;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_order_item_id", nullable = false)
    private PharmacyPurchaseOrderItem purchaseOrderItem;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false)
    private PharmacyBatch batch;

    @Column(nullable = false)
    private Integer quantity;

    @Column(name = "credit_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal creditAmount;

    public Long getId() { return id; }
    public PharmacySupplierReturn getSupplierReturn() { return supplierReturn; }
    public void setSupplierReturn(PharmacySupplierReturn supplierReturn) { this.supplierReturn = supplierReturn; }
    public PharmacyPurchaseOrderItem getPurchaseOrderItem() { return purchaseOrderItem; }
    public void setPurchaseOrderItem(PharmacyPurchaseOrderItem purchaseOrderItem) { this.purchaseOrderItem = purchaseOrderItem; }
    public PharmacyBatch getBatch() { return batch; }
    public void setBatch(PharmacyBatch batch) { this.batch = batch; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }
    public BigDecimal getCreditAmount() { return creditAmount; }
    public void setCreditAmount(BigDecimal creditAmount) { this.creditAmount = creditAmount; }
}
