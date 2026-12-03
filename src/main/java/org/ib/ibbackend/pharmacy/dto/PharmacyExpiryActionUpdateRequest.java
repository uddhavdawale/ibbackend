package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.ib.ibbackend.pharmacy.entity.PharmacyExpiryActionStatus;

import java.time.LocalDate;

public record PharmacyExpiryActionUpdateRequest(
        @NotNull @PositiveOrZero Long expectedVersion,
        @Positive Long assignedUserId,
        @NotNull LocalDate dueDate,
        @NotNull PharmacyExpiryActionStatus status,
        @NotBlank @Size(max = 500) String note
) {
}
