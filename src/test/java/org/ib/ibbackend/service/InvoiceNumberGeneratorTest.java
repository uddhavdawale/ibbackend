package org.ib.ibbackend.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class InvoiceNumberGeneratorTest {

    @Test
    void shouldGenerateLegacyTimestampedInvoiceNumbers() {
        for (int i = 0; i < 1_000; i++) {
            String invoiceNumber = InvoiceNumberGenerator.generate();
            assertTrue(invoiceNumber.matches("INV-\\d{12}-\\d{4}"));
        }
    }

    @Test
    void shouldGenerateGstr1CompatibleInvoiceNumbers() {
        for (int i = 0; i < 1_000; i++) {
            String invoiceNumber = InvoiceNumberGenerator.generateGstr1Compatible();
            assertTrue(invoiceNumber.matches("INV[0-9]{6}[A-Z0-9]{7}"));
            assertTrue(invoiceNumber.length() <= 16);
        }
    }
}
