package org.ib.ibbackend.pharmacy.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "pharmacy_stocktake_items")
public class PharmacyStocktakeItem {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "stocktake_id", nullable = false)
    private PharmacyStocktake stocktake;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_id", nullable = false)
    private PharmacyBatch batch;

    @Column(name = "before_quantity", nullable = false)
    private Integer beforeQuantity;

    @Column(name = "counted_quantity", nullable = false)
    private Integer countedQuantity;

    @Column(name = "delta_quantity", nullable = false)
    private Integer deltaQuantity;

    public Long getId() { return id; }
    public PharmacyStocktake getStocktake() { return stocktake; }
    public void setStocktake(PharmacyStocktake stocktake) { this.stocktake = stocktake; }
    public PharmacyBatch getBatch() { return batch; }
    public void setBatch(PharmacyBatch batch) { this.batch = batch; }
    public Integer getBeforeQuantity() { return beforeQuantity; }
    public void setBeforeQuantity(Integer beforeQuantity) { this.beforeQuantity = beforeQuantity; }
    public Integer getCountedQuantity() { return countedQuantity; }
    public void setCountedQuantity(Integer countedQuantity) { this.countedQuantity = countedQuantity; }
    public Integer getDeltaQuantity() { return deltaQuantity; }
    public void setDeltaQuantity(Integer deltaQuantity) { this.deltaQuantity = deltaQuantity; }
}
