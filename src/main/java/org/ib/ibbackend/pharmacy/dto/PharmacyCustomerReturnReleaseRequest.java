package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record PharmacyCustomerReturnReleaseRequest(
        @NotBlank @Size(max = 100) String batchNumber,
        @NotNull LocalDate expiryDate,
        @NotNull @Positive Integer quantity,
        @NotBlank @Size(max = 500) String inspectionNote
) {
}
