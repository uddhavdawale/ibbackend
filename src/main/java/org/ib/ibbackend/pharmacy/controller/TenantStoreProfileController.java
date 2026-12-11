package org.ib.ibbackend.pharmacy.controller;

import org.ib.ibbackend.pharmacy.dto.StoreTypeRequest;
import org.ib.ibbackend.retail.dto.RetailBusinessCategoryRequest;
import org.ib.ibbackend.retail.entity.RetailBusinessCategory;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.security.UserRolePolicy;
import org.ib.ibbackend.pharmacy.service.PharmacyInventoryService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/tenant/store-profile")
public class TenantStoreProfileController {

    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final PharmacyInventoryService pharmacyInventoryService;

    public TenantStoreProfileController(TenantRepository tenantRepository,
                                        UserRepository userRepository,
                                        PharmacyInventoryService pharmacyInventoryService) {
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.pharmacyInventoryService = pharmacyInventoryService;
    }

    @GetMapping
    public Map<String, Object> getStoreProfile() {
        Long tenantId = requireStoreAdminTenant();
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        return profile(tenant);
    }

    @PutMapping("/type")
    @Transactional
    public Map<String, Object> updateStoreType(@NotNull @Valid @RequestBody StoreTypeRequest request) {
        Long tenantId = requireStoreAdminTenant();
        Tenant tenant = tenantRepository.findByIdForUpdate(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        StoreType requested;
        try {
            requested = StoreType.valueOf(request.storeType().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "storeType must be RETAIL, MEDICAL, or PHARMACY");
        }

        StoreType current = tenant.getStoreType();
        if (current.usesPharmacyInventory() && !requested.usesPharmacyInventory()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Pharmacy inventory cannot be disabled after batch tracking is enabled");
        }
        if (!current.usesPharmacyInventory() && requested.usesPharmacyInventory()) {
            pharmacyInventoryService.initializeLegacyBatches(tenantId);
        }
        tenant.setStoreType(requested);
        if (requested.usesPharmacyInventory()) {
            tenant.setRetailBusinessCategory(null);
        } else if (tenant.getRetailBusinessCategory() == null) {
            tenant.setRetailBusinessCategory(RetailBusinessCategory.GENERAL);
        }
        return profile(tenantRepository.save(tenant));
    }

    @PutMapping("/business-category")
    @Transactional
    public Map<String, Object> updateBusinessCategory(
            @NotNull @Valid @RequestBody RetailBusinessCategoryRequest request) {
        Long tenantId = requireStoreAdminTenant();
        Tenant tenant = tenantRepository.findByIdForUpdate(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        if (tenant.getStoreType().usesPharmacyInventory()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Retail business categories are only available for RETAIL stores");
        }
        tenant.setRetailBusinessCategory(request.businessCategory());
        return profile(tenantRepository.save(tenant));
    }

    private Long requireStoreAdminTenant() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null) {
            throw new AccessDeniedException("Access denied");
        }
        User user = userRepository.findByEmail(authentication.getName())
                .or(() -> userRepository.findByUsername(authentication.getName()))
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
        if (user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())
                || !UserRolePolicy.isStoreAdmin(user.getRole()) || user.getTenant() == null) {
            throw new AccessDeniedException("Only a store admin can manage store type");
        }
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null || !tenantId.equals((long) user.getTenant().getId())) {
            throw new AccessDeniedException("Access denied");
        }
        return tenantId;
    }

    private Map<String, Object> profile(Tenant tenant) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("storeType", tenant.getStoreType());
        response.put("pharmacyInventoryEnabled", tenant.getStoreType().usesPharmacyInventory());
        RetailBusinessCategory category = tenant.getRetailBusinessCategory();
        if (!tenant.getStoreType().usesPharmacyInventory() && category == null) {
            category = RetailBusinessCategory.GENERAL;
        }
        response.put("businessCategory", tenant.getStoreType().usesPharmacyInventory()
                ? null : category.name());
        return response;
    }
}
