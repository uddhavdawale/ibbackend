package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.pharmacy.compliance.PharmacyGovernmentPageFetcher;
import org.ib.ibbackend.pharmacy.compliance.PharmacyGovernmentSourceCatalog;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceSourceState;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceSourceStateRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

@Service
public class PharmacyComplianceSourceCheckService {
    private static final Logger log = LoggerFactory.getLogger(PharmacyComplianceSourceCheckService.class);

    private final PharmacyComplianceSourceStateRepository sourceStateRepository;
    private final PharmacyComplianceStateService stateService;
    private final PharmacyGovernmentPageFetcher pageFetcher;

    public PharmacyComplianceSourceCheckService(
            PharmacyComplianceSourceStateRepository sourceStateRepository,
            PharmacyComplianceStateService stateService,
            PharmacyGovernmentPageFetcher pageFetcher) {
        this.sourceStateRepository = sourceStateRepository;
        this.stateService = stateService;
        this.pageFetcher = pageFetcher;
    }

    public void checkAll(Instant checkedAt) {
        for (PharmacyGovernmentSourceCatalog.Source source : PharmacyGovernmentSourceCatalog.SOURCES) {
            checkOne(source, checkedAt);
        }
    }

    void checkOne(PharmacyGovernmentSourceCatalog.Source source, Instant checkedAt) {
        PharmacyComplianceSourceState state = sourceStateRepository.findById(source.key())
                .orElseThrow(() -> new IllegalStateException(
                        "Compliance source state is missing for configured source " + source.key()));
        try {
            PharmacyGovernmentPageFetcher.FetchResult result =
                    pageFetcher.fetch(source, state.getEtag(), state.getLastModifiedHeader());
            if (result.status() == 304) {
                stateService.recordNotModified(source.key(), result.etag(), result.lastModified(), checkedAt);
                return;
            }
            if (result.error() != null) {
                stateService.recordFailure(source.key(), result.status(), result.error(), checkedAt);
                log.warn("Government compliance source check failed: sourceKey={}, status={}",
                        source.key(), result.status());
                return;
            }
            stateService.recordPage(source.key(), sha256(result.pageText()), result.etag(),
                    result.lastModified(), result.status(), checkedAt);
        } catch (IOException ex) {
            stateService.recordFailure(source.key(), null, "Network request failed", checkedAt);
            log.warn("Government compliance source is unavailable: sourceKey={}, errorType={}",
                    source.key(), ex.getClass().getSimpleName());
        }
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
