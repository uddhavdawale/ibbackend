package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.compliance.PharmacyGovernmentSourceCatalog;
import org.ib.ibbackend.pharmacy.dto.PharmacyComplianceReviewRequest;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceAlert;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceReview;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceReviewStatus;
import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceSourceState;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceAlertRepository;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceReviewRepository;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceSourceStateRepository;
import org.ib.ibbackend.pharmacy.repository.PharmacyComplianceUpdateProjection;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class PharmacyComplianceAdminService {
    private static final int MAX_PAGE_SIZE = 100;
    private static final Duration SOURCE_STALE_AFTER = Duration.ofHours(36);

    private final PharmacyComplianceSourceStateRepository sourceStateRepository;
    private final PharmacyComplianceAlertRepository alertRepository;
    private final PharmacyComplianceReviewRepository reviewRepository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;

    public PharmacyComplianceAdminService(
            PharmacyComplianceSourceStateRepository sourceStateRepository,
            PharmacyComplianceAlertRepository alertRepository,
            PharmacyComplianceReviewRepository reviewRepository,
            TenantRepository tenantRepository,
            UserRepository userRepository) {
        this.sourceStateRepository = sourceStateRepository;
        this.alertRepository = alertRepository;
        this.reviewRepository = reviewRepository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listSources() {
        requireAdminContext();
        Instant now = Instant.now();
        List<Map<String, Object>> result = new ArrayList<>();
        Map<String, PharmacyComplianceSourceState> states = sourceStateRepository.findAllById(
                        PharmacyGovernmentSourceCatalog.SOURCES.stream()
                                .map(PharmacyGovernmentSourceCatalog.Source::key).toList())
                .stream().collect(Collectors.toMap(
                        PharmacyComplianceSourceState::getSourceKey, Function.identity()));
        for (PharmacyGovernmentSourceCatalog.Source source : PharmacyGovernmentSourceCatalog.SOURCES) {
            PharmacyComplianceSourceState state = states.get(source.key());
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("sourceKey", source.key());
            view.put("name", source.name());
            view.put("category", source.category());
            view.put("url", source.url());
            view.put("reviewGuidance", source.reviewGuidance());
            view.put("lastCheckedAt", state == null ? null : state.getLastCheckedAt());
            view.put("lastHttpStatus", state == null ? null : state.getLastHttpStatus());
            view.put("lastError", state == null ? "Source has not been initialized" : state.getLastError());
            view.put("lastChangedAt", state == null ? null : state.getLastChangedAt());
            view.put("stale", state == null || state.getLastCheckedAt() == null
                    || state.getLastCheckedAt().isBefore(now.minus(SOURCE_STALE_AFTER)));
            result.add(view);
        }
        return result;
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listUpdates(int page, int size) {
        RequestContext context = requireAdminContext();
        Pageable pageable = PageRequest.of(Math.max(0, page), safePageSize(size));
        return alertRepository.findUpdatesForTenant(context.tenant().getId(), pageable)
                .map(this::projectionView);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getUpdate(Long alertId) {
        RequestContext context = requireAdminContext();
        PharmacyComplianceAlert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> notFound("Compliance update not found"));
        Map<String, Object> view = alertView(alert);
        view.put("reviewHistory", reviewRepository
                .findAllByTenantIdAndAlert_IdOrderByIdDesc(context.tenant().getId(), alertId)
                .stream().map(this::reviewView).toList());
        return view;
    }

    @Transactional
    public Map<String, Object> reviewUpdate(Long alertId, PharmacyComplianceReviewRequest request) {
        RequestContext context = requireAdminContext();
        PharmacyComplianceAlert alert = alertRepository.findByIdForUpdate(alertId)
                .orElseThrow(() -> notFound("Compliance update not found"));
        String note = request.note().trim();
        var previous = reviewRepository.findFirstByTenantIdAndAlert_IdOrderByIdDesc(
                context.tenant().getId(), alertId);
        if (previous.isPresent() && previous.get().getStatus() == request.status()
                && previous.get().getNote().equals(note)) {
            return reviewView(previous.get());
        }

        PharmacyComplianceReview review = new PharmacyComplianceReview();
        review.setTenantId(context.tenant().getId());
        review.setAlert(alert);
        review.setReviewedBy(context.user());
        review.setStatus(request.status());
        review.setNote(note);
        review.setReviewedAt(Instant.now());
        return reviewView(reviewRepository.save(review));
    }

    private Map<String, Object> projectionView(PharmacyComplianceUpdateProjection update) {
        PharmacyGovernmentSourceCatalog.Source source =
                PharmacyGovernmentSourceCatalog.require(update.getSourceKey());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", update.getId());
        view.put("sourceKey", source.key());
        view.put("sourceName", source.name());
        view.put("category", source.category());
        view.put("sourceUrl", source.url());
        view.put("alertType", update.getAlertType());
        view.put("detectedAt", update.getDetectedAt());
        view.put("reviewGuidance", update.getReviewGuidance());
        view.put("reviewStatus", update.getReviewStatus());
        view.put("reviewNote", update.getReviewNote());
        view.put("reviewedAt", update.getReviewedAt());
        view.put("requiresAttention", update.getReviewStatus() == null
                || PharmacyComplianceReviewStatus.ACTION_REQUIRED.name().equals(update.getReviewStatus()));
        return view;
    }

    private Map<String, Object> alertView(PharmacyComplianceAlert alert) {
        PharmacyGovernmentSourceCatalog.Source source =
                PharmacyGovernmentSourceCatalog.require(alert.getSourceState().getSourceKey());
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", alert.getId());
        view.put("sourceKey", source.key());
        view.put("sourceName", source.name());
        view.put("category", source.category());
        view.put("sourceUrl", source.url());
        view.put("alertType", alert.getType());
        view.put("contentHash", alert.getContentHash());
        view.put("detectedAt", alert.getDetectedAt());
        view.put("reviewGuidance", alert.getReviewGuidance());
        return view;
    }

    private Map<String, Object> reviewView(PharmacyComplianceReview review) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("alertId", review.getAlert().getId());
        view.put("status", review.getStatus());
        view.put("note", review.getNote());
        view.put("reviewedAt", review.getReviewedAt());
        view.put("reviewerUserId", review.getReviewedBy().getId());
        return view;
    }

    private RequestContext requireAdminContext() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) throw denied();
        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(this::denied);
        if (tenant.getStoreType() == null || !tenant.getStoreType().usesPharmacyInventory()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pharmacy inventory is not enabled");
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        String principal = authentication == null ? null : authentication.getName();
        User user = principal == null ? null : userRepository.findByEmail(principal)
                .or(() -> userRepository.findByUsername(principal)).orElse(null);
        if (user == null || user.getTenant() == null || !tenantId.equals((long) user.getTenant().getId())
                || user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())
                || (!UserRolePolicy.isStoreAdmin(user.getRole())
                && !"store_manager".equals(UserRolePolicy.normalize(user.getRole())))) {
            throw denied();
        }
        return new RequestContext(tenant, user);
    }

    private int safePageSize(int size) {
        return size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
    }

    private ResponseStatusException denied() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Only a store admin or store manager can review compliance updates");
    }

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private record RequestContext(Tenant tenant, User user) { }
}
