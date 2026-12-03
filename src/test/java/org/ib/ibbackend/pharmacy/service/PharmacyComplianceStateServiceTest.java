package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceAlert;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceSourceState;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceAlertRepository;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceSourceStateRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PharmacyComplianceStateServiceTest {
    private static final String SOURCE_KEY = "CDSCO_ACTS_RULES";

    @Test
    void createsInitialReviewAndOnlyAlertsWhenPageContentChanges() {
        var states = mock(PharmacyComplianceSourceStateRepository.class);
        var alerts = mock(PharmacyComplianceAlertRepository.class);
        var state = new PharmacyComplianceSourceState();
        state.setSourceKey(SOURCE_KEY);
        when(states.findById(SOURCE_KEY)).thenReturn(Optional.of(state));
        when(states.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = new PharmacyComplianceStateService(states, alerts);
        Instant firstCheck = Instant.parse("2026-12-03T00:00:00Z");

        service.recordPage(SOURCE_KEY, "hash-1", "\"v1\"", null, 200, firstCheck);

        verify(alerts).save(argThat(alert ->
                alert.getType() == PharmacyComplianceAlert.Type.INITIAL_REVIEW
                        && alert.getContentHash().equals("hash-1")));
        assertEquals("hash-1", state.getLastContentHash());
        assertEquals(firstCheck, state.getLastChangedAt());

        service.recordPage(SOURCE_KEY, "hash-1", "\"v1\"", null, 200, firstCheck.plusSeconds(60));
        verify(alerts, times(1)).save(any(PharmacyComplianceAlert.class));

        service.recordPage(SOURCE_KEY, "hash-2", "\"v2\"", null, 200, firstCheck.plusSeconds(120));
        verify(alerts).save(argThat(alert ->
                alert.getType() == PharmacyComplianceAlert.Type.PAGE_CHANGED
                        && alert.getContentHash().equals("hash-2")));
        assertEquals("hash-2", state.getLastContentHash());
    }

    @Test
    void recordsUnavailableSourceWithoutLosingLastKnownContentHash() {
        var states = mock(PharmacyComplianceSourceStateRepository.class);
        var alerts = mock(PharmacyComplianceAlertRepository.class);
        var state = new PharmacyComplianceSourceState();
        state.setSourceKey(SOURCE_KEY);
        state.setLastContentHash("last-good-hash");
        when(states.findById(SOURCE_KEY)).thenReturn(Optional.of(state));
        when(states.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var service = new PharmacyComplianceStateService(states, alerts);

        service.recordFailure(SOURCE_KEY, 503, "Government source returned HTTP 503",
                Instant.parse("2026-12-03T01:00:00Z"));

        assertEquals("last-good-hash", state.getLastContentHash());
        assertEquals(503, state.getLastHttpStatus());
        assertEquals("Government source returned HTTP 503", state.getLastError());
        verify(alerts, never()).save(any());
    }
}
