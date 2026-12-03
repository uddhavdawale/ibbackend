package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.List;

public record PharmacyStockTransferReceiveRequest(
        @NotEmpty @Size(max = 100) List<@Valid Item> items
) {
    public record Item(
            @NotNull @Positive Long transferItemId,
            @NotNull @PositiveOrZero Integer receivedQuantity,
            @Size(max = 300) String discrepancyReason
    ) {
    }
}
