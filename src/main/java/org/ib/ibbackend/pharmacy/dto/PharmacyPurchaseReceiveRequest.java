package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

public record PharmacyPurchaseReceiveRequest(
        @Size(max = 120) String supplierDeliveryReference,
        @NotEmpty List<@Valid Item> items
) {
    public record Item(
            @NotNull @Positive Long purchaseOrderItemId,
            @NotBlank @Size(max = 100) String batchNumber,
            @NotNull LocalDate expiryDate,
            @NotNull @Positive Integer quantity
    ) {
    }
}
