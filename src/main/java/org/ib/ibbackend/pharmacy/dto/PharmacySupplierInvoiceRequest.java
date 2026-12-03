package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PharmacySupplierInvoiceRequest(
        @NotBlank @Size(max = 120) String invoiceNumber,
        @NotNull LocalDate invoiceDate,
        LocalDate dueDate,
        @NotNull @DecimalMin(value = "0.01")
        @Digits(integer = 10, fraction = 2) BigDecimal invoiceAmount
) {
}
