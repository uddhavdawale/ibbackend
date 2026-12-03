package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record PharmacySupplierReturnRequest(
        @NotBlank @Size(max = 120) String creditNoteNumber,
        @NotBlank @Size(max = 500) String reason,
        @NotEmpty List<@Valid Item> items
) {
    public record Item(
            @NotNull @Positive Long purchaseOrderItemId,
            @NotNull @Positive Long batchId,
            @NotNull @Positive Integer quantity
    ) {
    }
}
