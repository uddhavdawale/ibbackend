package org.ib.ibbackend.service;

import org.ib.ibbackend.dto.SalesLedgerResponse;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.SalesLedgerRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SalesLedgerServiceTest {
    private final SalesLedgerRepository repository = mock(SalesLedgerRepository.class);
    private final SalesLedgerService service = new SalesLedgerService(repository);

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void requiresTenantContextBeforeQueryingLedger() {
        assertThrows(AccessDeniedException.class,
                () -> service.getLedger(0, 25, null, null, null, null, null));
    }

    @Test
    void scopesQueriesAndBoundsPageSize() {
        TenantContext.setCurrentTenant(42L);
        SalesLedgerResponse.Summary summary = new SalesLedgerResponse.Summary(
                BigDecimal.TEN, BigDecimal.ONE, BigDecimal.valueOf(9), 101, 0);
        when(repository.findPage(42, "shop", "GST", "PARTIAL",
                LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-31"), 100, 100))
                .thenReturn(List.of());
        when(repository.summarize(42, "shop", "GST", "PARTIAL",
                LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-31")))
                .thenReturn(summary);

        SalesLedgerResponse result = service.getLedger(
                1, 500, " shop ", "gst", "partial",
                LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-31"));

        assertEquals(100, result.page().size());
        assertEquals(2, result.page().totalPages());
        assertEquals(summary, result.summary());
        verify(repository).findPage(42, "shop", "GST", "PARTIAL",
                LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-31"), 100, 100);
    }

    @Test
    void rejectsUnsupportedFiltersAndReversedDateRange() {
        TenantContext.setCurrentTenant(42L);
        assertThrows(ResponseStatusException.class,
                () -> service.getLedger(0, 25, null, "ALL", null, null, null));
        assertThrows(ResponseStatusException.class,
                () -> service.getLedger(0, 25, null, null, null,
                        LocalDate.parse("2026-02-01"), LocalDate.parse("2026-01-01")));
    }
}
