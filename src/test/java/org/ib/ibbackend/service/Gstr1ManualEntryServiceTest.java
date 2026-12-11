package org.ib.ibbackend.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.ib.ibbackend.dto.Gstr1ManualEntryRequest;
import org.ib.ibbackend.entity.Gstr1ManualEntry;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.Gstr1ManualEntryRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Gstr1ManualEntryServiceTest {
    private Gstr1ManualEntryRepository entryRepository;
    private TenantRepository tenantRepository;
    private Gstr1ManualEntryService service;

    @BeforeEach
    void setUp() {
        entryRepository = mock(Gstr1ManualEntryRepository.class);
        tenantRepository = mock(TenantRepository.class);
        service = new Gstr1ManualEntryService(entryRepository, tenantRepository, new ObjectMapper());
        Tenant tenant = new Tenant();
        tenant.setId(17);
        when(tenantRepository.findByIdForInventoryRead(17L)).thenReturn(Optional.of(tenant));
        TenantContext.setCurrentTenant(17L);
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void createsTenantScopedEntryWithValidatedSectionData() {
        Tenant tenant = new Tenant();
        tenant.setId(17);
        when(tenantRepository.findByIdForInventoryRead(17L)).thenReturn(Optional.of(tenant));
        when(entryRepository.save(any(Gstr1ManualEntry.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        Gstr1ManualEntryRequest request = new Gstr1ManualEntryRequest(
                "2026-11",
                "exports",
                Map.of(
                        "Supplier_GSTIN", "27abcde1234f1z5",
                        "Invoice_No", "EXP-001",
                        "Invoice_Date", "2026-11-03",
                        "Invoice_Value", "118.00",
                        "GST_Payment_Option", "With payment",
                        "Tax_Rate", "18",
                        "Taxable_Value", "100.00"));

        var response = service.create(request);

        assertThat(response.section()).isEqualTo("exports");
        assertThat(response.period()).isEqualTo("2026-11");
        assertThat(response.values().get("Supplier_GSTIN")).isEqualTo("27ABCDE1234F1Z5");
        verify(entryRepository).save(any(Gstr1ManualEntry.class));
    }

    @Test
    void rejectsUnsupportedSectionsFieldsAndMalformedAmounts() {
        assertThatThrownBy(() -> service.create(new Gstr1ManualEntryRequest(
                "2026-11", "unknown", Map.of("Invoice_No", "A-1"))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("supported GSTR-1 section");

        assertThatThrownBy(() -> service.create(new Gstr1ManualEntryRequest(
                "2026-11", "exports", Map.of("Invoice_No", "A-1", "Unexpected", "value"))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("unsupported field");

        assertThatThrownBy(() -> service.create(new Gstr1ManualEntryRequest(
                "2026-11", "advances_received",
                Map.of("Place_of_Supply", "27", "Supply_Type", "INTRA", "Tax_Rate", "18",
                        "Gross_Advance_Received", "not-a-number"))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("must be a number");
    }

    @Test
    void requiresInvoiceIdentityFieldsForB2BFlags() {
        assertThatThrownBy(() -> service.create(new Gstr1ManualEntryRequest(
                "2026-11",
                "b2b_flags",
                Map.of(
                        "Invoice_No", "INV-001",
                        "Supplier_GSTIN", "27ABCDE1234F1Z5",
                        "Portal_Table", "4A",
                        "Tax_Rate", "18"))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Recipient GSTIN");
    }

    @Test
    void rejectsMalformedPeriodsAndNeverUpdatesAnEntryFromAnotherTenant() {
        assertThatThrownBy(() -> service.create(new Gstr1ManualEntryRequest(
                "2026-13", "exports", Map.of("Invoice_No", "A-1"))))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Return period");

        when(entryRepository.findByIdAndTenant_Id(88L, 17)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete(88L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("not found");
        verify(entryRepository).findByIdAndTenant_Id(88L, 17);
    }
}
