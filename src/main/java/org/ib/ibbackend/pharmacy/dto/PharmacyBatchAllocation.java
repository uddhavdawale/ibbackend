package org.ib.ibbackend.pharmacy.dto;

import java.time.LocalDate;

public record PharmacyBatchAllocation(
        Long productId,
        String productName,
        Long batchId,
        String batchNumber,
        LocalDate expiryDate,
        Integer quantity,
        String quantityUnit
) {
}
