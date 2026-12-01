package org.ib.ibbackend.dto;

import java.math.BigDecimal;
import java.util.List;

public record SalesLedgerResponse(
        List<SalesLedgerRow> content,
        PageMetadata page,
        Summary summary
) {
    public record PageMetadata(int number, int size, long totalElements, int totalPages) {
    }

    public record Summary(
            BigDecimal salesTotal,
            BigDecimal paidTotal,
            BigDecimal dueTotal,
            long invoiceCount,
            long cancelledCount
    ) {
    }
}
