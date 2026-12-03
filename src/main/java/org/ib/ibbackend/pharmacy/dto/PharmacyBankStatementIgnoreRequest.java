package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PharmacyBankStatementIgnoreRequest(
        @NotBlank @Size(max = 300) String reason
) {
}
