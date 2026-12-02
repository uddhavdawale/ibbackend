package org.ib.ibbackend.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.pharmacy.service.PharmacyInventoryService;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.InventoryMovementRepository;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class InventorySecurityService {

    private final ProductRepository productRepository;
    private final InventoryMovementRepository movementRepository;
    private final UserRepository userRepository;
    private final TenantRepository tenantRepository;
    private final PharmacyInventoryService pharmacyInventoryService;

    public InventorySecurityService(ProductRepository productRepository,
                                    InventoryMovementRepository movementRepository,
                                    UserRepository userRepository,
                                    TenantRepository tenantRepository,
                                    PharmacyInventoryService pharmacyInventoryService) {
        this.productRepository = productRepository;
        this.movementRepository = movementRepository;
        this.userRepository = userRepository;
        this.tenantRepository = tenantRepository;
        this.pharmacyInventoryService = pharmacyInventoryService;
    }

    @Transactional
    public Product applyMovement(Long productId,
                                 int deltaQty,
                                 InventoryMovement.MovementType movementType,
                                 String referenceType,
                                 String referenceId,
                                 String note,
                                 boolean requireApproval) {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }

        if (requireApproval) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Approval required for this inventory movement type");
        }

        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        Product product = productRepository.findByIdAndTenantIdForUpdate(productId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Product not found for tenant: " + productId));

        int beforeQty = product.getQuantity() == null ? 0 : product.getQuantity();
        if (deltaQty == Integer.MIN_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid stock quantity");
        }
        int afterQty;
        try {
            afterQty = Math.addExact(beforeQty, deltaQty);
        } catch (ArithmeticException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid stock quantity");
        }
        if (afterQty < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Insufficient stock for product: " + product.getName());
        }

        StoreType storeType = tenant.getStoreType();
        User currentUser = resolveCurrentUser();
        if (storeType.usesPharmacyInventory()) {
            pharmacyInventoryService.applyStockMovement(tenantId, product, deltaQty, movementType,
                    referenceType, referenceId, note, currentUser);
        }

        product.setQuantity(afterQty);
        Product saved = productRepository.save(product);

        InventoryMovement movement = new InventoryMovement();
        movement.setProduct(saved);
        movement.setTenant(saved.getTenant());
        movement.setUser(currentUser);
        movement.setMovementType(movementType);
        movement.setDeltaQty(deltaQty);
        movement.setBeforeQty(beforeQty);
        movement.setAfterQty(afterQty);
        movement.setReferenceType(referenceType);
        movement.setReferenceId(referenceId);
        movement.setNote(note);
        movementRepository.save(movement);

        return saved;
    }

    private User resolveCurrentUser() {
        String email = SecurityContextHolder.getContext().getAuthentication() != null
                ? SecurityContextHolder.getContext().getAuthentication().getName()
                : null;

        if (email == null || email.isBlank()) {
            return null;
        }

        return userRepository.findByEmail(email).orElse(null);
    }
}
