package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.dto.PharmacyComplianceReviewRequest;
import org.ib.ibbackend.pharmacy.entity.*;
import org.ib.ibbackend.pharmacy.repository.*;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PharmacyComplianceAdminServiceTest {
    @AfterEach
    void clearContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void listsUpdatesForCurrentStoreAndRecordsReviewDecision() {
        TestContext context = new TestContext("store_admin");
        PharmacyComplianceSourceState sourceState = new PharmacyComplianceSourceState();
        sourceState.setSourceKey("CDSCO_ACTS_RULES");
        PharmacyComplianceAlert alert = new PharmacyComplianceAlert();
        alert.setId(41L);
        alert.setSourceState(sourceState);
        alert.setType(PharmacyComplianceAlert.Type.PAGE_CHANGED);
        alert.setContentHash("abc");
        alert.setReviewGuidance("Ask a pharmacist to review");
        alert.setDetectedAt(Instant.parse("2026-12-03T00:00:00Z"));
        when(context.alerts.findUpdatesForTenant(eq(7), any(Pageable.class)))
                .thenReturn(Page.empty(PageRequest.of(0, 10)));
        when(context.alerts.findByIdForUpdate(41L)).thenReturn(Optional.of(alert));
        when(context.reviews.findFirstByTenantIdAndAlert_IdOrderByIdDesc(7, 41L))
                .thenReturn(Optional.empty());
        when(context.reviews.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        assertEquals(0, context.service.listUpdates(0, 10).getTotalElements());
        var saved = context.service.reviewUpdate(41L,
                new PharmacyComplianceReviewRequest(PharmacyComplianceReviewStatus.ACTION_REQUIRED,
                        "  Confirm with pharmacist and record action  "));

        verify(context.alerts).findUpdatesForTenant(eq(7), any(Pageable.class));
        assertEquals(41L, saved.get("alertId"));
        assertEquals(PharmacyComplianceReviewStatus.ACTION_REQUIRED, saved.get("status"));
        assertEquals("Confirm with pharmacist and record action", saved.get("note"));
        verify(context.reviews).save(argThat(review ->
                review.getTenantId().equals(7)
                        && review.getAlert().getId().equals(41L)
                        && review.getReviewedBy().getId().equals(99L)));
    }

    @Test
    void deniesInventoryOnlyRoleFromComplianceReview() {
        TestContext context = new TestContext("inventory_manager");

        assertThrows(ResponseStatusException.class, () -> context.service.listSources());

        verifyNoInteractions(context.sourceStates, context.alerts, context.reviews);
    }

    @Test
    void doesNotDuplicateAnIdenticalReviewSubmission() {
        TestContext context = new TestContext("store_admin");
        PharmacyComplianceAlert alert = new PharmacyComplianceAlert();
        alert.setId(41L);
        PharmacyComplianceReview previous = new PharmacyComplianceReview();
        previous.setAlert(alert);
        previous.setReviewedBy(context.users.findByEmail("admin@example.com").orElseThrow());
        previous.setStatus(PharmacyComplianceReviewStatus.NO_CHANGE);
        previous.setNote("Checked the official notice");
        previous.setReviewedAt(Instant.parse("2026-12-03T00:00:00Z"));
        when(context.alerts.findByIdForUpdate(41L)).thenReturn(Optional.of(alert));
        when(context.reviews.findFirstByTenantIdAndAlert_IdOrderByIdDesc(7, 41L))
                .thenReturn(Optional.of(previous));

        var result = context.service.reviewUpdate(41L,
                new PharmacyComplianceReviewRequest(PharmacyComplianceReviewStatus.NO_CHANGE,
                        "  Checked the official notice  "));

        assertEquals(PharmacyComplianceReviewStatus.NO_CHANGE, result.get("status"));
        assertEquals("Checked the official notice", result.get("note"));
        verify(context.reviews, never()).save(any());
    }

    @Test
    void loadsOnlyCurrentStoresReviewHistoryForUpdateDetail() {
        TestContext context = new TestContext("store_admin");
        PharmacyComplianceSourceState sourceState = new PharmacyComplianceSourceState();
        sourceState.setSourceKey("CDSCO_ACTS_RULES");
        PharmacyComplianceAlert alert = new PharmacyComplianceAlert();
        alert.setId(41L);
        alert.setSourceState(sourceState);
        alert.setType(PharmacyComplianceAlert.Type.PAGE_CHANGED);
        alert.setContentHash("abc");
        alert.setReviewGuidance("Ask a pharmacist to review");
        alert.setDetectedAt(Instant.parse("2026-12-03T00:00:00Z"));
        when(context.alerts.findById(41L)).thenReturn(Optional.of(alert));
        when(context.reviews.findAllByTenantIdAndAlert_IdOrderByIdDesc(7, 41L))
                .thenReturn(List.of());

        var result = context.service.getUpdate(41L);

        assertEquals(List.of(), result.get("reviewHistory"));
        verify(context.reviews).findAllByTenantIdAndAlert_IdOrderByIdDesc(7, 41L);
    }

    private static final class TestContext {
        final PharmacyComplianceSourceStateRepository sourceStates =
                mock(PharmacyComplianceSourceStateRepository.class);
        final PharmacyComplianceAlertRepository alerts = mock(PharmacyComplianceAlertRepository.class);
        final PharmacyComplianceReviewRepository reviews = mock(PharmacyComplianceReviewRepository.class);
        final TenantRepository tenants = mock(TenantRepository.class);
        final UserRepository users = mock(UserRepository.class);
        final PharmacyComplianceAdminService service = new PharmacyComplianceAdminService(
                sourceStates, alerts, reviews, tenants, users);

        TestContext(String role) {
            Tenant tenant = new Tenant();
            tenant.setId(7);
            tenant.setStoreType(StoreType.PHARMACY);
            User user = new User();
            user.setId(99L);
            user.setTenant(tenant);
            user.setEmail("admin@example.com");
            user.setRole(role);
            when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
            when(users.findByEmail("admin@example.com")).thenReturn(Optional.of(user));
            TenantContext.setCurrentTenant(7L);
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken("admin@example.com", null, List.of()));
        }
    }
}
