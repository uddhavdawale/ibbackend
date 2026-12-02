package org.ib.ibbackend.pharmacy.entity;

public enum StoreType {
    RETAIL,
    MEDICAL,
    PHARMACY;

    public boolean usesPharmacyInventory() {
        return this == MEDICAL || this == PHARMACY;
    }
}
