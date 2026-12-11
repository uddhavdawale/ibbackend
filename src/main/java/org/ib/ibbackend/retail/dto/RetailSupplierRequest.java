package org.ib.ibbackend.retail.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

public record RetailSupplierRequest(
        @NotBlank @Size(max = 160) String name,
        @Size(max = 120) String contactName,
        @Size(max = 32) String phone,
        @Email @Size(max = 255) String email,
        @Size(max = 15) String gstin,
        @Size(max = 500) String address,
        Boolean active,
        @DecimalMin("0.00") @Digits(integer = 10, fraction = 2) BigDecimal openingBalance,
        @Size(max = 16) String openingBalanceType,
        LocalDate openingBalanceDate
) {
}
