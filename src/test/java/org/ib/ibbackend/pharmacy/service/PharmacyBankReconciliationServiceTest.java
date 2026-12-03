package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.dto.PharmacyBankStatementImportRequest;
import org.ib.ibbackend.pharmacy.entity.*;
import org.ib.ibbackend.pharmacy.repository.*;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PharmacyBankReconciliationServiceTest {
    @AfterEach
    void clearContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void importsRowsAndReplaysSameIdempotentRequest() {
        TestContext context = new TestContext();
        PharmacyBankStatementImportRequest request = request(new BigDecimal("125.50"));
        when(context.statements.findByTenantIdAndIdempotencyKey(7L, "bank-1"))
                .thenReturn(Optional.empty());
        when(context.statements.saveAndFlush(any())).thenAnswer(invocation -> {
            PharmacyBankStatement statement = invocation.getArgument(0);
            statement.setId(11L);
            return statement;
        });

        var first = context.service.importStatement(request, "bank-1");
        when(context.statements.findByTenantIdAndIdempotencyKey(7L, "bank-1"))
                .thenReturn(Optional.of(context.statementWithHash(request, "bank-1")));
        var replay = context.service.importStatement(request, "bank-1");

        assertEquals(11L, first.get("id"));
        assertEquals(false, first.get("idempotentReplay"));
        assertEquals(true, replay.get("idempotentReplay"));
        verify(context.lines, times(1)).save(any(PharmacyBankStatementLine.class));
    }

    @Test
    void rejectsAmountsWithMoreThanTwoSignificantDecimalPlaces() {
        TestContext context = new TestContext();
        var error = assertThrows(ResponseStatusException.class,
                () -> context.service.importStatement(request(new BigDecimal("12.345")), "bank-2"));
        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
    }

    @Test
    void matchesOnlySameTenantSupplierPaymentsWithExactAmount() {
        TestContext context = new TestContext();
        PharmacyBankStatement statement = context.statementWithHash(request(new BigDecimal("125.50")), "bank-3");
        PharmacyBankStatementLine line = new PharmacyBankStatementLine();
        line.setId(21L);
        line.setStatement(statement);
        line.setDirection("DEBIT");
        line.setAmount(new BigDecimal("125.50"));
        line.setStatus(PharmacyBankStatementLine.Status.UNMATCHED);
        when(context.statements.findByIdAndTenantIdForUpdate(11L, 7L)).thenReturn(Optional.of(statement));
        when(context.lines.findByIdAndStatementAndTenantForUpdate(21L, 11L, 7L))
                .thenReturn(Optional.of(line));
        PharmacySupplierPayment payment = mock(PharmacySupplierPayment.class);
        when(payment.getId()).thenReturn(31L);
        when(payment.getAmount()).thenReturn(new BigDecimal("125.50"));
        when(context.payments.findByIdAndTenantIdForUpdate(31L, 7L)).thenReturn(Optional.of(payment));
        when(context.lines.saveAndFlush(line)).thenReturn(line);

        var matched = context.service.matchPayment(11L, 21L, 31L);

        assertEquals("MATCHED", matched.get("status").toString());
        assertEquals(31L, matched.get("supplierPaymentId"));
        assertEquals(PharmacyBankStatementLine.Status.MATCHED, line.getStatus());
    }

    @Test
    void rejectsStatementFromAnotherTenant() {
        TestContext context = new TestContext();
        when(context.statements.findByIdAndTenantIdForUpdate(11L, 7L)).thenReturn(Optional.empty());
        var error = assertThrows(ResponseStatusException.class,
                () -> context.service.matchPayment(11L, 21L, 31L));
        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
    }

    private PharmacyBankStatementImportRequest request(BigDecimal amount) {
        return new PharmacyBankStatementImportRequest("BANK-JAN",
                LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31),
                List.of(new PharmacyBankStatementImportRequest.Entry(
                        LocalDate.of(2026, 1, 8), amount,
                        PharmacyBankStatementImportRequest.Direction.DEBIT, "UTR-1")));
    }

    private final class TestContext {
        final PharmacyBankStatementRepository statements = mock(PharmacyBankStatementRepository.class);
        final PharmacyBankStatementLineRepository lines = mock(PharmacyBankStatementLineRepository.class);
        final PharmacySupplierPaymentRepository payments = mock(PharmacySupplierPaymentRepository.class);
        final TenantRepository tenants = mock(TenantRepository.class);
        final UserRepository users = mock(UserRepository.class);
        final Tenant tenant = new Tenant();
        final User user = new User();
        final PharmacyBankReconciliationService service =
                new PharmacyBankReconciliationService(statements, lines, payments, tenants, users);

        TestContext() {
            tenant.setId(7);
            tenant.setStoreType(StoreType.PHARMACY);
            user.setTenant(tenant);
            user.setEmail("owner@example.com");
            user.setRole("store_admin");
            when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
            when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(user));
            TenantContext.setCurrentTenant(7L);
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));
        }

        PharmacyBankStatement statementWithHash(PharmacyBankStatementImportRequest request, String key) {
            PharmacyBankStatement statement = new PharmacyBankStatement();
            statement.setId(11L);
            statement.setTenant(tenant);
            statement.setIdempotencyKey(key);
            statement.setRequestHash(hash(request));
            return statement;
        }

        private String hash(PharmacyBankStatementImportRequest request) {
            try {
                var digest = java.security.MessageDigest.getInstance("SHA-256");
                return java.util.HexFormat.of().formatHex(
                        digest.digest(request.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }
}
