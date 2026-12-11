package org.ib.ibbackend.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record SupplierLedgerRow(
        String id,
        String supplierKey,
        String supplierType,
        Long supplierId,
        String supplierName,
        String entryType,
        LocalDate transactionDate,
        BigDecimal balanceDelta,
        String description,
        String sourceType,
        Long sourceId,
        BigDecimal openingBalance,
        BigDecimal closingBalance
) {
}
