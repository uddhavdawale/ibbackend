package org.ib.ibbackend.dto;

public record SupplierLedgerOption(
        String key,
        String supplierType,
        Long supplierId,
        String supplierName
) {
}
