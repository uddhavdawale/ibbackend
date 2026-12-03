package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.pharmacy.compliance.PharmacyGovernmentPageFetcher;
import org.ib.ibbackend.pharmacy.compliance.PharmacyGovernmentSourceCatalog;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceSourceState;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceSourceStateRepository;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;

import static org.mockito.Mockito.*;

class PharmacyComplianceSourceCheckServiceTest {
    private static final PharmacyGovernmentSourceCatalog.Source SOURCE =
            PharmacyGovernmentSourceCatalog.SOURCES.get(0);

    @Test
    void recordsNormalizedPageWhenSourceChanges() throws Exception {
        var states = mock(PharmacyComplianceSourceStateRepository.class);
        var recorder = mock(PharmacyComplianceStateService.class);
        var fetcher = mock(PharmacyGovernmentPageFetcher.class);
        var state = new PharmacyComplianceSourceState();
        state.setSourceKey(SOURCE.key());
        state.setEtag("\"old\"");
        state.setLastModifiedHeader("Wed, 02 Dec 2026 10:00:00 GMT");
        when(states.findById(SOURCE.key())).thenReturn(Optional.of(state));
        when(fetcher.fetch(SOURCE, state.getEtag(), state.getLastModifiedHeader()))
                .thenReturn(new PharmacyGovernmentPageFetcher.FetchResult(
                        200, "Updated legal notice", "\"new\"", "Thu, 03 Dec 2026 10:00:00 GMT", null));
        var service = new PharmacyComplianceSourceCheckService(states, recorder, fetcher);
        Instant checkedAt = Instant.parse("2026-12-03T01:00:00Z");

        service.checkOne(SOURCE, checkedAt);

        verify(recorder).recordPage(SOURCE.key(),
                "f6cf5f3a9dc45578ae1fa0eb671f15d630f253fa3e05586accaecf0b1e03ce83",
                "\"new\"", "Thu, 03 Dec 2026 10:00:00 GMT", 200, checkedAt);
    }

    @Test
    void recordsFetchFailureAndLeavesPreviousContentForNextComparison() throws Exception {
        var states = mock(PharmacyComplianceSourceStateRepository.class);
        var recorder = mock(PharmacyComplianceStateService.class);
        var fetcher = mock(PharmacyGovernmentPageFetcher.class);
        var state = new PharmacyComplianceSourceState();
        state.setSourceKey(SOURCE.key());
        state.setLastContentHash("saved-hash");
        when(states.findById(SOURCE.key())).thenReturn(Optional.of(state));
        when(fetcher.fetch(SOURCE, null, null)).thenThrow(new IOException("network unavailable"));
        var service = new PharmacyComplianceSourceCheckService(states, recorder, fetcher);
        Instant checkedAt = Instant.parse("2026-12-03T02:00:00Z");

        service.checkOne(SOURCE, checkedAt);

        verify(recorder).recordFailure(SOURCE.key(), null, "Network request failed", checkedAt);
        verify(recorder, never()).recordPage(anyString(), anyString(), any(), any(), anyInt(), any());
    }

    @Test
    void recordsNotModifiedResponseWithoutCreatingAnotherPageAlert() throws Exception {
        var states = mock(PharmacyComplianceSourceStateRepository.class);
        var recorder = mock(PharmacyComplianceStateService.class);
        var fetcher = mock(PharmacyGovernmentPageFetcher.class);
        var state = new PharmacyComplianceSourceState();
        state.setSourceKey(SOURCE.key());
        when(states.findById(SOURCE.key())).thenReturn(Optional.of(state));
        when(fetcher.fetch(SOURCE, null, null))
                .thenReturn(new PharmacyGovernmentPageFetcher.FetchResult(
                        304, null, "\"cached\"", "Thu, 03 Dec 2026 10:00:00 GMT", null));
        var service = new PharmacyComplianceSourceCheckService(states, recorder, fetcher);
        Instant checkedAt = Instant.parse("2026-12-03T03:00:00Z");

        service.checkOne(SOURCE, checkedAt);

        verify(recorder).recordNotModified(SOURCE.key(), "\"cached\"",
                "Thu, 03 Dec 2026 10:00:00 GMT", checkedAt);
        verify(recorder, never()).recordPage(anyString(), anyString(), any(), any(), anyInt(), any());
        verify(recorder, never()).recordFailure(anyString(), any(), anyString(), any());
    }

    @Test
    void recordsHttpFailureWithoutCreatingPageAlert() throws Exception {
        var states = mock(PharmacyComplianceSourceStateRepository.class);
        var recorder = mock(PharmacyComplianceStateService.class);
        var fetcher = mock(PharmacyGovernmentPageFetcher.class);
        var state = new PharmacyComplianceSourceState();
        state.setSourceKey(SOURCE.key());
        when(states.findById(SOURCE.key())).thenReturn(Optional.of(state));
        when(fetcher.fetch(SOURCE, null, null))
                .thenReturn(new PharmacyGovernmentPageFetcher.FetchResult(
                        503, null, null, null, "Government source returned HTTP 503"));
        var service = new PharmacyComplianceSourceCheckService(states, recorder, fetcher);
        Instant checkedAt = Instant.parse("2026-12-03T04:00:00Z");

        service.checkOne(SOURCE, checkedAt);

        verify(recorder).recordFailure(SOURCE.key(), 503,
                "Government source returned HTTP 503", checkedAt);
        verify(recorder, never()).recordPage(anyString(), anyString(), any(), any(), anyInt(), any());
    }
}
