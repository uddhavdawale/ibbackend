package org.ib.ibbackend.service;

import org.ib.ibbackend.dto.SupplierLedgerResponse;
import org.ib.ibbackend.dto.SupplierLedgerRow;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.repository.SupplierLedgerRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SupplierLedgerServiceTest {
    private final SupplierLedgerRepository repository = mock(SupplierLedgerRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final SupplierLedgerService service = new SupplierLedgerService(repository, tenants, users);

    @AfterEach
    void clearRequestContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsPaginatedLedgerAndRetailSupplierOptionsForAuthorizedTenant() {
        Tenant tenant = tenant(StoreType.RETAIL);
        authenticate(tenant, "store_admin");
        when(repository.countMatching(7, true, false, "vendor", "RETAIL:12", null, null)).thenReturn(1L);
        when(repository.findPage(7, true, false, "vendor", "RETAIL:12", null, null, 0, 25))
                .thenReturn(List.of());
        when(repository.summarize(7, true, false, "vendor", "RETAIL:12", null, null))
                .thenReturn(new SupplierLedgerResponse.Summary(
                        new BigDecimal("100.00"), new BigDecimal("25.00"), new BigDecimal("10.00"),
                        BigDecimal.ZERO, new BigDecimal("65.00"), new BigDecimal("65.00"),
                        BigDecimal.ZERO, 1));

        SupplierLedgerResponse response = service.getLedger(0, 0, " vendor ", " RETAIL:12 ", null, null);

        assertEquals(25, response.page().size());
        assertEquals(1, response.page().totalElements());
        assertEquals(new BigDecimal("65.00"), response.summary().outstandingPayable());
        verify(repository).findSupplierOptions(7, true, false);
    }

    @Test
    void includesPharmacySourcesForMedicalTenants() {
        Tenant tenant = tenant(StoreType.MEDICAL);
        authenticate(tenant, "billing_manager");
        when(repository.countMatching(7, false, true, null, null, null, null)).thenReturn(0L);
        when(repository.findPage(7, false, true, null, null, null, null, 0, 25)).thenReturn(List.of());
        when(repository.summarize(7, false, true, null, null, null, null))
                .thenReturn(new SupplierLedgerResponse.Summary(
                        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0));

        service.getLedger(0, 25, null, null, null, null);

        verify(repository).findSupplierOptions(7, false, true);
    }

    @Test
    void rejectsUnauthorizedRolesAndReversedDateRanges() {
        Tenant tenant = tenant(StoreType.RETAIL);
        authenticate(tenant, "store_inventory_viewer");

        assertThrows(AccessDeniedException.class,
                () -> service.getLedger(0, 25, null, null, null, null));
        verifyNoInteractions(repository);

        authenticate(tenant, "store_admin");
        assertThrows(ResponseStatusException.class, () -> service.getLedger(
                0, 25, null, null, LocalDate.parse("2026-12-02"), LocalDate.parse("2026-12-01")));
        verifyNoInteractions(repository);
    }

    @Test
    void exportEscapesCsvAndNeutralizesSpreadsheetFormulas() throws Exception {
        SupplierLedgerService.AccessScope scope = new SupplierLedgerService.AccessScope(7, true, false);
        SupplierLedgerRow row = new SupplierLedgerRow(
                "RETAIL:1", "RETAIL:2", "RETAIL", 2L, "=Vendor", "SUPPLIER_BILL",
                LocalDate.parse("2026-12-01"), new BigDecimal("100.00"), "Invoice, 1",
                "PURCHASE_ORDER", 9L, BigDecimal.ZERO, new BigDecimal("100.00"));
        doAnswer(invocation -> {
            Consumer<SupplierLedgerRow> consumer = invocation.getArgument(7);
            consumer.accept(row);
            return null;
        }).when(repository).streamMatchingRows(
                eq(7), eq(true), eq(false), isNull(), isNull(), isNull(), isNull(), any());

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        service.writeCsv(scope, null, null, null, null, output);
        String csv = output.toString(StandardCharsets.UTF_8);

        assertTrue(csv.contains("\"'=Vendor\""));
        assertTrue(csv.contains("\"Invoice, 1\""));
        assertTrue(csv.contains("\"0\",\"100.00\""));
    }

    private Tenant tenant(StoreType storeType) {
        Tenant tenant = new Tenant();
        tenant.setId(7);
        tenant.setStoreType(storeType);
        User user = new User();
        user.setEmail("ledger@example.com");
        user.setRole("store_admin");
        user.setTenant(tenant);
        TenantContext.setCurrentTenant(7L);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("ledger@example.com")).thenReturn(Optional.of(user));
        return tenant;
    }

    private void authenticate(Tenant tenant, String role) {
        User user = new User();
        user.setEmail("ledger@example.com");
        user.setRole(role);
        user.setTenant(tenant);
        when(users.findByEmail("ledger@example.com")).thenReturn(Optional.of(user));
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("ledger@example.com", "password"));
    }
}
