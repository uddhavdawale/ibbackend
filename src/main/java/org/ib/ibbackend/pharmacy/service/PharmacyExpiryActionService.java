package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.dto.PharmacyExpiryActionCreateRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyExpiryActionUpdateRequest;
import org.ib.ibbackend.pharmacy.entity.PharmacyBatch;
import org.ib.ibbackend.pharmacy.entity.PharmacyExpiryAction;
import org.ib.ibbackend.pharmacy.entity.PharmacyExpiryActionStatus;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.pharmacy.repository.PharmacyBatchRepository;
import org.ib.ibbackend.pharmacy.repository.PharmacyExpiryActionRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class PharmacyExpiryActionService {
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_REVIEW_WINDOW_DAYS = 365;

    private final PharmacyExpiryActionRepository actionRepository;
    private final PharmacyBatchRepository batchRepository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;

    public PharmacyExpiryActionService(PharmacyExpiryActionRepository actionRepository,
                                       PharmacyBatchRepository batchRepository,
                                       TenantRepository tenantRepository,
                                       UserRepository userRepository) {
        this.actionRepository = actionRepository;
        this.batchRepository = batchRepository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listCandidates(int withinDays, int page, int size) {
        Long tenantId = requireContext().tenantId();
        if (withinDays < 1 || withinDays > MAX_REVIEW_WINDOW_DAYS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "withinDays must be between 1 and " + MAX_REVIEW_WINDOW_DAYS);
        }
        LocalDate today = LocalDate.now();
        Pageable pageable = PageRequest.of(Math.max(page, 0), safePageSize(size),
                Sort.by("expiryDate").ascending().and(Sort.by("receivedAt").ascending()));
        return batchRepository.searchExpiryReviewCandidates(
                        tenantId, today, today.plusDays(withinDays), pageable)
                .map(batch -> expiryCandidateView(batch, today));
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listActions(PharmacyExpiryActionStatus status,
                                                  Long assignedUserId,
                                                  LocalDate dueFrom,
                                                  LocalDate dueTo,
                                                  int page,
                                                  int size) {
        Long tenantId = requireContext().tenantId();
        if (dueFrom != null && dueTo != null && dueFrom.isAfter(dueTo)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "dueFrom must be on or before dueTo");
        }
        Pageable pageable = PageRequest.of(Math.max(page, 0), safePageSize(size),
                Sort.by("dueDate").ascending().and(Sort.by("createdAt").ascending()));
        return actionRepository.searchTenantActions(tenantId, status, status != null,
                        assignedUserId, assignedUserId != null, dueFrom, dueTo, pageable)
                .map(this::actionView);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listDueReminders(int withinDays, int page, int size) {
        Long tenantId = requireContext().tenantId();
        if (withinDays < 0 || withinDays > 30) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "withinDays must be between 0 and 30");
        }
        Pageable pageable = PageRequest.of(Math.max(page, 0), safePageSize(size),
                Sort.by("dueDate").ascending().and(Sort.by("id").ascending()));
        return actionRepository.findDueReminderActions(tenantId,
                        java.util.List.of(PharmacyExpiryActionStatus.OPEN,
                                PharmacyExpiryActionStatus.IN_PROGRESS),
                        LocalDate.now().plusDays(withinDays), pageable)
                .map(this::actionView);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getAction(Long actionId) {
        Long tenantId = requireContext().tenantId();
        PharmacyExpiryAction action = actionRepository.findByIdAndTenantId(actionId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Expiry action not found"));
        return actionView(action);
    }

    @Transactional
    public Map<String, Object> createAction(PharmacyExpiryActionCreateRequest request) {
        RequestContext context = requireContext();
        User actor = context.user();
        PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(
                        request.batchId(), context.tenantId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));
        LocalDate today = LocalDate.now();
        LocalDate expiryDate = batch.getExpiryDate();
        int quantity = batch.getAvailableQuantity() == null ? 0 : batch.getAvailableQuantity();
        if (expiryDate == null || expiryDate.isBefore(today) || !batch.isSaleable() || quantity <= 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Expiry review actions require positive, saleable stock that has not expired");
        }
        if (expiryDate.isAfter(today.plusDays(MAX_REVIEW_WINDOW_DAYS))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Batch is outside the expiry review window");
        }
        if (request.dueDate().isBefore(today) || request.dueDate().isAfter(expiryDate)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Due date must be today or later and no later than the batch expiry");
        }
        if (actionRepository.existsByTenantIdAndBatchIdAndStatusIn(context.tenantId(), batch.getId(),
                java.util.List.of(PharmacyExpiryActionStatus.OPEN, PharmacyExpiryActionStatus.IN_PROGRESS))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This batch already has an open expiry review action");
        }

        User assignee = resolveAssignee(request.assignedUserId(), context.tenantId());
        PharmacyExpiryAction action = new PharmacyExpiryAction();
        action.setTenant(batch.getTenant());
        action.setBatch(batch);
        action.setAssignedUser(assignee);
        action.setCreatedBy(actor);
        action.setUpdatedBy(actor);
        action.setDueDate(request.dueDate());
        action.setNote(request.note().trim());
        action.setUpdatedAt(Instant.now());
        return actionView(actionRepository.saveAndFlush(action));
    }

    @Transactional
    public Map<String, Object> updateAction(Long actionId, PharmacyExpiryActionUpdateRequest request) {
        RequestContext context = requireContext();
        User actor = context.user();
        PharmacyExpiryAction action = actionRepository.findByIdAndTenantIdForUpdate(
                        actionId, context.tenantId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Expiry action not found"));
        if (!request.expectedVersion().equals(action.getVersion())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Expiry action changed; refresh it before saving");
        }
        if (action.getStatus() == PharmacyExpiryActionStatus.REVIEWED
                || action.getStatus() == PharmacyExpiryActionStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Completed expiry actions cannot be changed");
        }
        if (!isAllowedTransition(action.getStatus(), request.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Expiry action cannot move from " + action.getStatus() + " to " + request.status());
        }
        LocalDate expiryDate = action.getBatch().getExpiryDate();
        if (expiryDate == null || request.dueDate().isAfter(expiryDate)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Due date cannot be later than the batch expiry");
        }

        User assignee = resolveAssignee(request.assignedUserId(), context.tenantId());
        action.setAssignedUser(assignee);
        action.setDueDate(request.dueDate());
        action.setStatus(request.status());
        action.setNote(request.note().trim());
        action.setUpdatedBy(actor);
        action.setUpdatedAt(Instant.now());
        action.setCompletedAt(request.status() == PharmacyExpiryActionStatus.REVIEWED
                || request.status() == PharmacyExpiryActionStatus.CANCELLED ? Instant.now() : null);
        return actionView(actionRepository.saveAndFlush(action));
    }

    private RequestContext requireContext() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        if (tenant.getStoreType() == null || !tenant.getStoreType().usesPharmacyInventory()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Pharmacy inventory is not enabled");
        }
        User user = currentUser();
        if (user == null || user.getTenant() == null
                || !tenantId.equals((long) user.getTenant().getId())
                || user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        if (!UserRolePolicy.canManagePharmacyInventory(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only store admins, store managers, or inventory managers can manage expiry actions");
        }
        return new RequestContext(tenantId, user);
    }

    private User currentUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null) return null;
        return userRepository.findByEmail(authentication.getName())
                .or(() -> userRepository.findByUsername(authentication.getName()))
                .orElse(null);
    }

    private User resolveAssignee(Long userId, Long tenantId) {
        if (userId == null) return null;
        int numericTenantId;
        try {
            numericTenantId = Math.toIntExact(tenantId);
        } catch (ArithmeticException ex) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        User user = userRepository.findByIdAndTenant_IdForUpdate(userId, numericTenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Assignee must be an active user in this store"));
        if (user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())
                || !UserRolePolicy.canManagePharmacyInventory(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Assignee must be an active inventory manager, store manager, or store admin");
        }
        return user;
    }

    private boolean isAllowedTransition(PharmacyExpiryActionStatus current,
                                        PharmacyExpiryActionStatus next) {
        if (current == next) return true;
        return current == PharmacyExpiryActionStatus.OPEN
                && (next == PharmacyExpiryActionStatus.IN_PROGRESS
                    || next == PharmacyExpiryActionStatus.REVIEWED
                    || next == PharmacyExpiryActionStatus.CANCELLED)
                || current == PharmacyExpiryActionStatus.IN_PROGRESS
                    && (next == PharmacyExpiryActionStatus.REVIEWED
                        || next == PharmacyExpiryActionStatus.CANCELLED);
    }

    private Map<String, Object> expiryCandidateView(PharmacyBatch batch, LocalDate today) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("batchId", batch.getId());
        view.put("productId", batch.getProduct().getId());
        view.put("productName", batch.getProduct().getName());
        view.put("sku", batch.getProduct().getSku());
        view.put("batchNumber", batch.getBatchNumber());
        view.put("expiryDate", batch.getExpiryDate());
        view.put("daysUntilExpiry", java.time.temporal.ChronoUnit.DAYS.between(today, batch.getExpiryDate()));
        view.put("availableQuantity", batch.getAvailableQuantity());
        return view;
    }

    private Map<String, Object> actionView(PharmacyExpiryAction action) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", action.getId());
        view.put("batchId", action.getBatch().getId());
        view.put("productId", action.getBatch().getProduct().getId());
        view.put("productName", action.getBatch().getProduct().getName());
        view.put("sku", action.getBatch().getProduct().getSku());
        view.put("batchNumber", action.getBatch().getBatchNumber());
        view.put("expiryDate", action.getBatch().getExpiryDate());
        view.put("availableQuantity", action.getBatch().getAvailableQuantity());
        view.put("assignedUserId", action.getAssignedUser() == null ? null : action.getAssignedUser().getId());
        view.put("assignedUserName", action.getAssignedUser() == null
                ? null : displayName(action.getAssignedUser()));
        view.put("status", action.getStatus());
        view.put("dueDate", action.getDueDate());
        view.put("note", action.getNote());
        view.put("createdByUserId", action.getCreatedBy().getId());
        view.put("updatedByUserId", action.getUpdatedBy().getId());
        view.put("createdAt", action.getCreatedAt());
        view.put("updatedAt", action.getUpdatedAt());
        view.put("completedAt", action.getCompletedAt());
        view.put("version", action.getVersion());
        return view;
    }

    private String displayName(User user) {
        if (user.getOwnerName() != null && !user.getOwnerName().isBlank()) return user.getOwnerName();
        if (user.getUsername() != null && !user.getUsername().isBlank()) return user.getUsername();
        return "Store user";
    }

    private int safePageSize(int size) {
        return size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
    }

    private record RequestContext(Long tenantId, User user) {
    }
}
