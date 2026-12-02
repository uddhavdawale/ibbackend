package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PharmacyStockReceiptRequest(
        @NotNull @Positive Long productId,
        @NotBlank @Size(max = 100) String batchNumber,
        @NotNull LocalDate expiryDate,
        @NotNull @Positive Integer quantity,
        @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal purchasePrice,
        @Size(max = 120) String supplierReference
) {
}
