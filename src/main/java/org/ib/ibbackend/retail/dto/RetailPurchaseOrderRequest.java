package org.ib.ibbackend.retail.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

public record RetailPurchaseOrderRequest(
        @NotNull @Positive Long supplierId,
        @NotBlank @Size(max = 80) String purchaseOrderNumber,
        @Size(max = 500) String notes,
        @NotEmpty List<@Valid Item> items
) {
    public record Item(
            @NotNull @Positive Long productId,
            @NotNull @Positive Integer quantity,
            @NotNull @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal unitCost,
            @DecimalMin("0.00") @jakarta.validation.constraints.DecimalMax("100.00")
            @Digits(integer = 3, fraction = 2) BigDecimal taxRate,
            @Size(max = 32) String quantityUnit
    ) {
    }
}
