package org.ib.ibbackend.pharmacy.entity;

import jakarta.persistence.*;
import org.ib.ibbackend.entity.Product;

import java.math.BigDecimal;

@Entity
@Table(name = "pharmacy_purchase_order_items")
public class PharmacyPurchaseOrderItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "purchase_order_id", nullable = false)
    private PharmacyPurchaseOrder purchaseOrder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(name = "ordered_quantity", nullable = false)
    private Integer orderedQuantity;

    @Column(name = "received_quantity", nullable = false)
    private Integer receivedQuantity = 0;

    @Column(name = "returned_quantity", nullable = false)
    private Integer returnedQuantity = 0;

    @Column(name = "ordered_unit", nullable = false, length = 32)
    private String orderedUnit = "unit";

    @Column(name = "inventory_unit", nullable = false, length = 32)
    private String inventoryUnit = "unit";

    @Column(name = "units_per_order_unit", nullable = false)
    private Integer unitsPerOrderUnit = 1;

    @Column(name = "received_inventory_quantity", nullable = false)
    private Integer receivedInventoryQuantity = 0;

    @Column(name = "unit_cost", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitCost;

    @Column(name = "tax_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal taxRate = BigDecimal.ZERO;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public PharmacyPurchaseOrder getPurchaseOrder() { return purchaseOrder; }
    public void setPurchaseOrder(PharmacyPurchaseOrder purchaseOrder) { this.purchaseOrder = purchaseOrder; }
    public Product getProduct() { return product; }
    public void setProduct(Product product) { this.product = product; }
    public Integer getOrderedQuantity() { return orderedQuantity; }
    public void setOrderedQuantity(Integer orderedQuantity) { this.orderedQuantity = orderedQuantity; }
    public Integer getReceivedQuantity() { return receivedQuantity; }
    public void setReceivedQuantity(Integer receivedQuantity) { this.receivedQuantity = receivedQuantity; }
    public Integer getReturnedQuantity() { return returnedQuantity; }
    public void setReturnedQuantity(Integer returnedQuantity) { this.returnedQuantity = returnedQuantity; }
    public String getOrderedUnit() { return orderedUnit; }
    public void setOrderedUnit(String orderedUnit) { this.orderedUnit = orderedUnit; }
    public String getInventoryUnit() { return inventoryUnit; }
    public void setInventoryUnit(String inventoryUnit) { this.inventoryUnit = inventoryUnit; }
    public Integer getUnitsPerOrderUnit() { return unitsPerOrderUnit; }
    public void setUnitsPerOrderUnit(Integer unitsPerOrderUnit) { this.unitsPerOrderUnit = unitsPerOrderUnit; }
    public Integer getReceivedInventoryQuantity() { return receivedInventoryQuantity; }
    public void setReceivedInventoryQuantity(Integer receivedInventoryQuantity) {
        this.receivedInventoryQuantity = receivedInventoryQuantity;
    }
    public BigDecimal getUnitCost() { return unitCost; }
    public void setUnitCost(BigDecimal unitCost) { this.unitCost = unitCost; }
    public BigDecimal getTaxRate() { return taxRate; }
    public void setTaxRate(BigDecimal taxRate) { this.taxRate = taxRate; }
}
