package org.ib.ibbackend.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.pharmacy.service.PharmacyInventoryService;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.InventoryMovementRepository;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class InventorySecurityServicePharmacyGateTest {

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void retainsExistingRetailStockFlowWithoutPharmacyBatchMutation() {
        ProductRepository products = mock(ProductRepository.class);
        InventoryMovementRepository movements = mock(InventoryMovementRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        PharmacyInventoryService pharmacy = mock(PharmacyInventoryService.class);
        Tenant tenant = new Tenant();
        tenant.setId(7);
        tenant.setStoreType(StoreType.RETAIL);
        Product product = new Product();
        product.setId(11L);
        product.setQuantity(5);
        product.setTenant(tenant);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(products.findByIdAndTenantIdForUpdate(11L, 7L)).thenReturn(Optional.of(product));
        when(products.save(product)).thenReturn(product);
        TenantContext.setCurrentTenant(7L);

        InventorySecurityService service = new InventorySecurityService(products, movements,
                mock(UserRepository.class), tenants, pharmacy);
        service.applyMovement(11L, -2, InventoryMovement.MovementType.SALE,
                "INVOICE", "INV-11", "sale", false);

        assertEquals(3, product.getQuantity());
        verify(pharmacy, never()).applyStockMovement(anyLong(), any(), anyInt(), any(),
                any(), any(), any(), any());
    }
}
