package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.util.List;

public record PharmacyPurchaseOrderRequest(
        @NotNull @Positive Long supplierId,
        @NotBlank @Size(max = 80) String purchaseOrderNumber,
        @Size(max = 500) String notes,
        @NotEmpty List<@Valid Item> items
) {
    public record Item(
            @NotNull @Positive Long productId,
            @NotNull @Positive Integer quantity,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitCost,
            @DecimalMin("0.00") @DecimalMax("100.00")
            @Digits(integer = 3, fraction = 2) BigDecimal taxRate,
            @Size(max = 32) String quantityUnit
    ) {
        public Item(Long productId, Integer quantity, BigDecimal unitCost, BigDecimal taxRate) {
            this(productId, quantity, unitCost, taxRate, null);
        }
    }
}
