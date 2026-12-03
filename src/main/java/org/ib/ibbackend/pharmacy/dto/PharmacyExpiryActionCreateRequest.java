package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record PharmacyExpiryActionCreateRequest(
        @NotNull @Positive Long batchId,
        @Positive Long assignedUserId,
        @NotNull LocalDate dueDate,
        @NotBlank @Size(max = 500) String note
) {
}
