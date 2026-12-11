package org.ib.ibbackend.retail.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.repository.InventoryMovementRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.retail.dto.RetailInventoryMovementResponse;
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;

@Service
public class RetailInventoryMovementService {
    private static final int MAX_PAGE_SIZE = 100;
    private static final Duration DEFAULT_WINDOW = Duration.ofDays(30);
    private static final Duration MAX_WINDOW = Duration.ofDays(366);

    private final InventoryMovementRepository movementRepository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;

    public RetailInventoryMovementService(InventoryMovementRepository movementRepository,
                                          TenantRepository tenantRepository,
                                          UserRepository userRepository) {
        this.movementRepository = movementRepository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public Page<RetailInventoryMovementResponse> listMovements(
            Long productId,
            InventoryMovement.MovementType movementType,
            String referenceType,
            String referenceId,
            Instant from,
            Instant to,
            int page,
            int size) {
        Long tenantId = requireRetailInventoryReader();
        Instant now = Instant.now();
        Instant effectiveTo = to == null ? now : to;
        Instant effectiveFrom = from == null ? effectiveTo.minus(DEFAULT_WINDOW) : from;
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw badRequest("The from timestamp must not be after the to timestamp");
        }
        if (Duration.between(effectiveFrom, effectiveTo).compareTo(MAX_WINDOW) > 0) {
            throw badRequest("Inventory history date range cannot exceed 366 days");
        }
        if (productId != null && productId <= 0) {
            throw badRequest("Product ID must be positive");
        }

        String normalizedReferenceType = normalizeFilter(referenceType, 40, "Reference type");
        String normalizedReferenceId = normalizeFilter(referenceId, 120, "Reference ID");
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
        PageRequest pageable = PageRequest.of(safePage, safeSize);

        return movementRepository.findRetailHistory(tenantId, productId, movementType,
                        normalizedReferenceType, normalizedReferenceId, effectiveFrom, effectiveTo, pageable)
                .map(movement -> new RetailInventoryMovementResponse(
                        movement.getId(),
                        movement.getProduct().getId(),
                        movement.getProduct().getName(),
                        movement.getProduct().getSku(),
                        movement.getProduct().getInventoryUnit(),
                        movement.getMovementType().name(),
                        movement.getDeltaQty(),
                        movement.getBeforeQty(),
                        movement.getAfterQty(),
                        movement.getReferenceType(),
                        movement.getReferenceId(),
                        movement.getNote(),
                        movement.getCreatedAt()));
    }

    private Long requireRetailInventoryReader() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw denied();
        }
        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(this::denied);
        if (tenant.getStoreType() != StoreType.RETAIL) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Retail inventory history is not enabled");
        }

        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null) {
            throw denied();
        }
        User user = userRepository.findByEmail(authentication.getName())
                .or(() -> userRepository.findByUsername(authentication.getName()))
                .filter(candidate -> !candidate.isDisabled()
                        && !UserRolePolicy.isDisabledRole(candidate.getRole()))
                .orElseThrow(this::denied);
        if (user.getTenant() == null || tenantId != (long) user.getTenant().getId()
                || !UserRolePolicy.canManagePharmacyInventory(user.getRole())) {
            throw denied();
        }
        return tenantId;
    }

    private String normalizeFilter(String value, int maxLength, String label) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.length() > maxLength) {
            throw badRequest(label + " is too long");
        }
        return normalized;
    }

    private ResponseStatusException denied() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
