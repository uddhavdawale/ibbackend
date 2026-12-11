package org.ib.ibbackend.retail.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.repository.InventoryMovementRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RetailInventoryMovementServiceTest {
    private final InventoryMovementRepository movements = mock(InventoryMovementRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final RetailInventoryMovementService service =
            new RetailInventoryMovementService(movements, tenants, users);

    @AfterEach
    void clearContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void listsTenantScopedMovementHistoryWithProductStockUnit() {
        Tenant tenant = retailTenant();
        User user = inventoryManager(tenant);
        Product product = new Product();
        product.setId(11L);
        product.setName("Dining chair");
        product.setSku("CHAIR-1");
        product.setInventoryUnit("piece");
        InventoryMovement movement = new InventoryMovement();
        movement.setId(42L);
        movement.setProduct(product);
        movement.setMovementType(InventoryMovement.MovementType.RECEIPT);
        movement.setDeltaQty(6);
        movement.setBeforeQty(2);
        movement.setAfterQty(8);
        movement.setCreatedAt(Instant.parse("2026-12-01T10:00:00Z"));
        authenticate(tenant, user);
        when(movements.findRetailHistory(eq(7L), eq(11L),
                eq(InventoryMovement.MovementType.RECEIPT), eq("RETAIL_PURCHASE_RECEIPT"),
                eq("RGRN-1"), any(Instant.class), any(Instant.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(movement)));

        var result = service.listMovements(11L, InventoryMovement.MovementType.RECEIPT,
                " RETAIL_PURCHASE_RECEIPT ", " RGRN-1 ", null, null, 0, 1000);

        assertEquals(1, result.getTotalElements());
        assertEquals("piece", result.getContent().get(0).inventoryUnit());
        assertEquals(6, result.getContent().get(0).deltaQuantity());
        verify(movements).findRetailHistory(eq(7L), eq(11L),
                eq(InventoryMovement.MovementType.RECEIPT), eq("RETAIL_PURCHASE_RECEIPT"),
                eq("RGRN-1"), any(Instant.class), any(Instant.class), argThat(pageable ->
                        pageable.getPageSize() == 100 && pageable.getPageNumber() == 0));
    }

    @Test
    void rejectsTenantMismatchAndNonRetailStore() {
        Tenant tenant = retailTenant();
        User user = inventoryManager(tenant);
        authenticate(tenant, user);
        user.setTenant(retailTenant(8));

        ResponseStatusException mismatch = assertThrows(ResponseStatusException.class,
                () -> service.listMovements(null, null, null, null, null, null, 0, 50));
        assertEquals(403, mismatch.getStatusCode().value());
        verifyNoInteractions(movements);

        user.setTenant(tenant);
        tenant.setStoreType(StoreType.PHARMACY);
        ResponseStatusException pharmacy = assertThrows(ResponseStatusException.class,
                () -> service.listMovements(null, null, null, null, null, null, 0, 50));
        assertEquals(404, pharmacy.getStatusCode().value());
        verifyNoInteractions(movements);
    }

    @Test
    void rejectsHistoryRangesLongerThanOneYear() {
        Tenant tenant = retailTenant();
        authenticate(tenant, inventoryManager(tenant));
        Instant to = Instant.parse("2026-12-04T00:00:00Z");

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.listMovements(null, null, null, null,
                        to.minusSeconds(367L * 24 * 60 * 60), to, 0, 50));

        assertEquals(400, exception.getStatusCode().value());
        verifyNoInteractions(movements);
    }

    private Tenant retailTenant() {
        return retailTenant(7);
    }

    private Tenant retailTenant(int id) {
        Tenant tenant = new Tenant();
        tenant.setId(id);
        tenant.setStoreType(StoreType.RETAIL);
        return tenant;
    }

    private User inventoryManager(Tenant tenant) {
        User user = new User();
        user.setEmail("manager@example.com");
        user.setRole("inventory_manager");
        user.setTenant(tenant);
        return user;
    }

    private void authenticate(Tenant tenant, User user) {
        TenantContext.setCurrentTenant((long) tenant.getId());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user.getEmail(), null, List.of()));
        when(tenants.findByIdForInventoryRead((long) tenant.getId())).thenReturn(Optional.of(tenant));
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
    }
}
