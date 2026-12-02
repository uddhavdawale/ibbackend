package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record PharmacyBatchWriteOffRequest(
        @Positive int quantity,
        @NotBlank @Size(max = 500) String reason
) {
}
