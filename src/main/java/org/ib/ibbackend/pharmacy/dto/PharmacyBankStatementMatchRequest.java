package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record PharmacyBankStatementMatchRequest(@NotNull @Positive Long supplierPaymentId) {
}
