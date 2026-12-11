package org.ib.ibbackend.dto;

import java.math.BigDecimal;
import java.util.List;

public record SupplierLedgerResponse(
        List<SupplierLedgerRow> content,
        PageMetadata page,
        Summary summary,
        List<SupplierLedgerOption> supplierOptions
) {
    public record PageMetadata(int number, int size, long totalElements, int totalPages) {
    }

    public record Summary(
            BigDecimal billed,
            BigDecimal paid,
            BigDecimal supplierCredits,
            BigDecimal openingBalance,
            BigDecimal balance,
            BigDecimal outstandingPayable,
            BigDecimal supplierCredit,
            long supplierCount
    ) {
    }
}
