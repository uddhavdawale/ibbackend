package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record PharmacyStockTransferCreateRequest(
        @NotNull @Positive Long destinationTenantId,
        @NotEmpty @Size(max = 100) List<@Valid Item> items
) {
    public record Item(@NotNull @Positive Long batchId, @NotNull @Positive Integer quantity) {
    }
}
