package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record PharmacyRecallCreateRequest(
        @NotNull @Positive Long productId,
        @NotBlank @Size(max = 120) String recallReference,
        @NotBlank @Size(max = 500) String reason,
        @NotEmpty @Size(max = 100) List<@NotNull @Positive Long> batchIds
) {
}
