package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record PharmacyExpiredBatchDisposalRequest(
        @NotNull @Positive Integer quantity,
        @NotBlank @Pattern(regexp = "APPROVED_DISPOSAL_PROVIDER|INTERNAL_DESTRUCTION|OTHER")
        String disposalMethod,
        @NotBlank @Size(max = 350) String reason,
        @Size(max = 120) String disposalReference
) {
}
