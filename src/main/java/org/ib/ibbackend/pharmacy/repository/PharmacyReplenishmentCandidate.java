package org.ib.ibbackend.pharmacy.repository;

public interface PharmacyReplenishmentCandidate {
    Long getProductId();
    String getProductName();
    String getSku();
    Integer getMinimumStock();
    Integer getProductQuantity();
    Long getBatchQuantity();
    Long getSaleableQuantity();
    Long getUnitsSoldLast30Days();
    Long getOpenOrderQuantity();
    Long getTargetStock();
}
