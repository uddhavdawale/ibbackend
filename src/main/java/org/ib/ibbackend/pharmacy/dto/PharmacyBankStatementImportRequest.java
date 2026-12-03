package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record PharmacyBankStatementImportRequest(
        @Size(max = 120) String statementReference,
        @NotNull LocalDate periodStart,
        @NotNull LocalDate periodEnd,
        @NotEmpty @Size(max = 500) List<@Valid Entry> entries
) {
    public record Entry(
            @NotNull LocalDate transactionDate,
            @NotNull @DecimalMin(value = "0.01") BigDecimal amount,
            @NotNull Direction direction,
            @Size(max = 255) String externalReference
    ) {
    }

    public enum Direction {
        DEBIT,
        CREDIT
    }
}
