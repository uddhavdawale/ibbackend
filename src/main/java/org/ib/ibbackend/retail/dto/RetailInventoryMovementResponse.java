package org.ib.ibbackend.retail.dto;

import java.time.Instant;

public record RetailInventoryMovementResponse(
        Long id,
        Long productId,
        String productName,
        String sku,
        String inventoryUnit,
        String movementType,
        Integer deltaQuantity,
        Integer quantityBefore,
        Integer quantityAfter,
        String referenceType,
        String referenceId,
        String note,
        Instant occurredAt
) {
}
