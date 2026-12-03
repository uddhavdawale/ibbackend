package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.List;

public record PharmacyStocktakeRequest(
        @NotBlank @Size(max = 500) String reason,
        @NotEmpty @Size(max = 500) List<@Valid Item> items
) {
    public record Item(
            @NotNull @Positive Long batchId,
            @NotNull @PositiveOrZero Integer expectedQuantity,
            @NotNull @PositiveOrZero Integer countedQuantity
    ) {
    }
}
