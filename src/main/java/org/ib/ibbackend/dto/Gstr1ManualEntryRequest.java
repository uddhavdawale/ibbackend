package org.ib.ibbackend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

public record Gstr1ManualEntryRequest(
        @NotBlank String period,
        @NotBlank String section,
        @NotNull @NotEmpty Map<String, String> values) {
}
