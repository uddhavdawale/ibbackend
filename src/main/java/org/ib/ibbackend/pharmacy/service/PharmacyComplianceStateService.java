package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.pharmacy.compliance.PharmacyGovernmentSourceCatalog;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceAlert;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceSourceState;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceAlertRepository;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceSourceStateRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;

@Service
public class PharmacyComplianceStateService {
    private final PharmacyComplianceSourceStateRepository sourceStateRepository;
    private final PharmacyComplianceAlertRepository alertRepository;

    public PharmacyComplianceStateService(PharmacyComplianceSourceStateRepository sourceStateRepository,
                                          PharmacyComplianceAlertRepository alertRepository) {
        this.sourceStateRepository = sourceStateRepository;
        this.alertRepository = alertRepository;
    }

    @Transactional
    public void recordPage(String sourceKey, String contentHash, String etag,
                           String lastModified, int httpStatus, Instant checkedAt) {
        PharmacyComplianceSourceState state = requireState(sourceKey);
        PharmacyComplianceAlert.Type alertType = state.getLastContentHash() == null
                ? PharmacyComplianceAlert.Type.INITIAL_REVIEW
                : Objects.equals(state.getLastContentHash(), contentHash)
                ? null : PharmacyComplianceAlert.Type.PAGE_CHANGED;

        state.setLastContentHash(contentHash);
        state.setLastCheckedAt(checkedAt);
        state.setLastHttpStatus(httpStatus);
        state.setLastError(null);
        state.setEtag(etag);
        state.setLastModifiedHeader(lastModified);
        if (alertType != null) {
            state.setLastChangedAt(checkedAt);
            PharmacyComplianceAlert alert = new PharmacyComplianceAlert();
            alert.setSourceState(state);
            alert.setType(alertType);
            alert.setContentHash(contentHash);
            alert.setReviewGuidance(PharmacyGovernmentSourceCatalog.require(sourceKey).reviewGuidance());
            alert.setDetectedAt(checkedAt);
            alertRepository.save(alert);
        }
        sourceStateRepository.save(state);
    }

    @Transactional
    public void recordNotModified(String sourceKey, String etag, String lastModified,
                                  Instant checkedAt) {
        PharmacyComplianceSourceState state = requireState(sourceKey);
        state.setLastCheckedAt(checkedAt);
        state.setLastHttpStatus(304);
        state.setLastError(null);
        if (etag != null) state.setEtag(etag);
        if (lastModified != null) state.setLastModifiedHeader(lastModified);
        sourceStateRepository.save(state);
    }

    @Transactional
    public void recordFailure(String sourceKey, Integer httpStatus, String safeError, Instant checkedAt) {
        PharmacyComplianceSourceState state = requireState(sourceKey);
        state.setLastCheckedAt(checkedAt);
        state.setLastHttpStatus(httpStatus);
        state.setLastError(safeError);
        sourceStateRepository.save(state);
    }

    private PharmacyComplianceSourceState requireState(String sourceKey) {
        return sourceStateRepository.findById(sourceKey)
                .orElseThrow(() -> new IllegalStateException(
                        "Compliance source state is missing for configured source " + sourceKey));
    }
}
