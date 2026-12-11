package org.ib.ibbackend.controller;

import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.InvoiceRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.*;

class GSTControllerTest {
    private final InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
    private final GSTController controller = new GSTController();

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void summaryUsesDatabaseAggregateWithoutLoadingInvoiceRows() {
        TenantContext.setCurrentTenant(17L);
        ReflectionTestUtils.setField(controller, "invoiceRepository", invoiceRepository);
        when(invoiceRepository.getTotalRevenueByTenantId(17L)).thenReturn(new BigDecimal("1234.56"));
        when(invoiceRepository.getTotalGstAmountByTenantId(17L)).thenReturn(new BigDecimal("187.42"));

        var response = controller.getSummary();

        assertEquals(1234, response.getBody().get("totalSales"));
        assertEquals(187, response.getBody().get("taxCollected"));
        assertNull(response.getBody().get("returnsFiled"));
        assertFalse((Boolean) response.getBody().get("filingStatusTracked"));
        verify(invoiceRepository).getTotalGstAmountByTenantId(17L);
        verify(invoiceRepository, never()).findByTenantId(eq(17L), any());
    }

    @Test
    void filingStatusEndpointDoesNotReportUnsynchronizedPortalDataAsFiled() {
        TenantContext.setCurrentTenant(17L);

        var response = controller.getFilings();

        assertEquals(HttpStatus.NOT_IMPLEMENTED, response.getStatusCode());
        assertEquals(
                "GST portal filing status is not synchronized with this application.",
                response.getBody().get("message"));
    }
}
