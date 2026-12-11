package org.ib.ibbackend.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PromotionOfferCreateRequest(
        String name,
        Long productId,
        String discountType,
        BigDecimal discountValue,
        LocalDate startsOn,
        LocalDate endsOn,
        Integer maxRedemptions
) {
}
