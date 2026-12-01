package org.ib.ibbackend.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record SalesLedgerRow(
        Long id,
        String billType,
        String invoiceNo,
        String customerName,
        String customerPhone,
        LocalDate date,
        BigDecimal total,
        BigDecimal paid,
        BigDecimal due,
        String paymentMethod,
        String paymentStatus,
        String invoiceStatus
) {
}
