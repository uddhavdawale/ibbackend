package org.ib.ibbackend.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public record PromotionOfferResponse(
        Long id,
        String name,
        String code,
        Long productId,
        String productName,
        String discountType,
        BigDecimal discountValue,
        BigDecimal originalPrice,
        BigDecimal discountAmount,
        BigDecimal offerPrice,
        LocalDate startsOn,
        LocalDate endsOn,
        Integer maxRedemptions,
        int redemptionCount,
        boolean active,
        LocalDateTime createdAt
) {
}
