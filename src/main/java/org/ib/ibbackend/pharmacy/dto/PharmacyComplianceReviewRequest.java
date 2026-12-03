package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceReviewStatus;

public record PharmacyComplianceReviewRequest(
        @NotNull PharmacyComplianceReviewStatus status,
        @NotBlank @Size(max = 1000) String note
) {
}
