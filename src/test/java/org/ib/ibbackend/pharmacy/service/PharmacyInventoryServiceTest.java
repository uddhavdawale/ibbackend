package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.pharmacy.dto.PharmacyStockReceiptRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyBatchVerificationRequest;
import org.ib.ibbackend.pharmacy.entity.PharmacyBatch;
import org.ib.ibbackend.pharmacy.entity.PharmacyBatchMovement;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.repository.*;
import org.ib.ibbackend.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PharmacyInventoryServiceTest {

    @AfterEach
    void clearRequestContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void consumesSaleableBatchesInSuppliedFefoOrder() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        PharmacyInventoryService service = service(batches, batchMovements, products);
        Product product = product(10);
        PharmacyBatch first = batch(product, 4);
        PharmacyBatch next = batch(product, 6);
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(10L);
        when(batches.findSaleableForUpdate(eq(7L), eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(first, next));

        service.applyStockMovement(7L, product, -7, InventoryMovement.MovementType.SALE,
                "INVOICE", "INV-1", "sale", null);

        assertEquals(0, first.getAvailableQuantity());
        assertEquals(3, next.getAvailableQuantity());
        verify(batchMovements, times(2)).save(any());
    }

    @Test
    void rejectsSaleWhenOnlyExpiredOrHeldQuantityIsLeft() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        PharmacyInventoryService service = service(batches, batchMovements, products);
        Product product = product(5);
        PharmacyBatch saleable = batch(product, 3);
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(5L);
        when(batches.findSaleableForUpdate(eq(7L), eq(1L), any(LocalDate.class)))
                .thenReturn(List.of(saleable));

        assertThrows(ResponseStatusException.class, () -> service.applyStockMovement(
                7L, product, -4, InventoryMovement.MovementType.SALE,
                "INVOICE", "INV-2", "sale", null));
    }

    @Test
    void replaysAReceiptWithTheSameIdempotencyKeyWithoutAddingStockTwice() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        InventoryMovementRepository movements = mock(InventoryMovementRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants, movements, users);

        Tenant tenant = new Tenant();
        tenant.setId(7);
        tenant.setStoreType(StoreType.PHARMACY);
        User owner = new User();
        owner.setEmail("owner@example.com");
        owner.setRole("store_admin");
        owner.setTenant(tenant);
        Product product = product(0);
        PharmacyBatch batch = batch(product, 4);
        AtomicReference<PharmacyBatchMovement> storedReceipt = new AtomicReference<>();
        batch.setId(31L);
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(products.save(product)).thenReturn(product);
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(0L);
        when(batches.findByTenantIdAndProductIdAndBatchNumber(7L, 1L, "B-31"))
                .thenReturn(Optional.empty());
        when(batches.save(any(PharmacyBatch.class))).thenAnswer(invocation -> {
            PharmacyBatch saved = invocation.getArgument(0);
            saved.setId(31L);
            return saved;
        });
        when(batches.findByIdAndTenantIdForUpdate(31L, 7L)).thenReturn(Optional.of(batch));
        when(batchMovements.findByTenantIdAndIdempotencyKey(7L, "receipt-31"))
                .thenAnswer(invocation -> Optional.ofNullable(storedReceipt.get()));
        when(batchMovements.save(any(PharmacyBatchMovement.class))).thenAnswer(invocation -> {
            PharmacyBatchMovement saved = invocation.getArgument(0);
            storedReceipt.set(saved);
            return saved;
        });
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));
        PharmacyStockReceiptRequest request = new PharmacyStockReceiptRequest(
                1L, "B-31", LocalDate.now().plusDays(100), 4, new BigDecimal("2.50"), "SUP-1");

        PharmacyInventoryService.PharmacyStockReceiptResult first =
                service.receiveStock(request, "receipt-31");
        PharmacyInventoryService.PharmacyStockReceiptResult replay =
                service.receiveStock(request, "receipt-31");

        assertEquals(4, product.getQuantity());
        assertEquals(4, replay.batch().getAvailableQuantity());
        assertEquals(false, first.replayed());
        assertEquals(true, replay.replayed());
        verify(products, times(1)).save(product);
        verify(movements, times(1)).save(any());
    }

    @Test
    void verifiesMigratedOpeningBatchBeforeMakingItSaleable() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants,
                mock(InventoryMovementRepository.class), users);
        Tenant tenant = new Tenant();
        tenant.setId(7);
        tenant.setStoreType(StoreType.PHARMACY);
        User owner = new User();
        owner.setEmail("owner@example.com");
        owner.setRole("store_admin");
        owner.setTenant(tenant);
        Product product = product(5);
        PharmacyBatch batch = batch(product, 5);
        batch.setId(31L);
        batch.setBatchNumber("LEGACY-1");
        batch.setLegacyBatch(true);
        batch.setSaleable(false);
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(batches.findByIdAndTenantId(31L, 7L)).thenReturn(Optional.of(batch));
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(batches.findByIdAndTenantIdForUpdate(31L, 7L)).thenReturn(Optional.of(batch));
        when(batches.findByTenantIdAndProductIdAndBatchNumber(7L, 1L, "B-31"))
                .thenReturn(Optional.empty());
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(5L);
        when(batches.save(any(PharmacyBatch.class))).thenAnswer(invocation -> {
            PharmacyBatch saved = invocation.getArgument(0);
            if (saved.getId() == null) {
                saved.setId(51L);
            }
            return saved;
        });
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        Map<String, Object> response = service.verifyLegacyBatch(31L,
                new PharmacyBatchVerificationRequest("B-31", LocalDate.now().plusDays(100), 5),
                "verify-31");

        assertEquals(0, batch.getAvailableQuantity());
        assertEquals(false, batch.isLegacyBatch());
        assertEquals("B-31", response.get("batchNumber"));
        assertEquals(5, response.get("verifiedQuantity"));
        verify(batchMovements, times(2)).save(any(PharmacyBatchMovement.class));
    }

    @Test
    void listsTenantWriteOffHistoryWithBatchAndReasonDetails() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, mock(ProductRepository.class), tenants,
                mock(InventoryMovementRepository.class), users);
        Tenant tenant = new Tenant();
        tenant.setId(7);
        tenant.setStoreType(StoreType.PHARMACY);
        User owner = new User();
        owner.setEmail("owner@example.com");
        owner.setRole("store_admin");
        owner.setTenant(tenant);
        Product product = product(6);
        PharmacyBatch batch = batch(product, 6);
        batch.setId(41L);
        batch.setBatchNumber("DEMO-BATCH");
        PharmacyBatchMovement movement = new PharmacyBatchMovement();
        movement.setTenant(tenant);
        movement.setProduct(product);
        movement.setBatch(batch);
        movement.setMovementType("WRITE_OFF");
        movement.setDeltaQuantity(-2);
        movement.setBeforeQuantity(8);
        movement.setAfterQuantity(6);
        movement.setNote("Damaged packaging");
        movement.setCreatedAt(Instant.parse("2026-12-02T10:00:00Z"));
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(batchMovements.searchTenantWriteOffs(eq(7L), isNull(), eq(false), isNull(), eq(false),
                isNull(), eq(false), any(Pageable.class))).thenReturn(new PageImpl<>(List.of(movement)));
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        var result = service.listWriteOffs(null, null, null, 0, 50);

        assertEquals(1, result.getTotalElements());
        assertEquals("WRITE_OFF", result.getContent().get(0).get("movementType"));
        assertEquals("DEMO-BATCH", result.getContent().get(0).get("batchNumber"));
        assertEquals(-2, result.getContent().get(0).get("deltaQuantity"));
        assertEquals("Damaged packaging", result.getContent().get(0).get("note"));
    }

    private PharmacyInventoryService service(PharmacyBatchRepository batches,
                                               PharmacyBatchMovementRepository batchMovements,
                                               ProductRepository products) {
        return new PharmacyInventoryService(batches, batchMovements, products,
                mock(TenantRepository.class), mock(InventoryMovementRepository.class),
                mock(UserRepository.class));
    }

    private Product product(int quantity) {
        Product product = new Product();
        product.setId(1L);
        product.setQuantity(quantity);
        Tenant tenant = new Tenant();
        tenant.setId(7);
        product.setTenant(tenant);
        return product;
    }

    private PharmacyBatch batch(Product product, int quantity) {
        PharmacyBatch batch = new PharmacyBatch();
        batch.setTenant(product.getTenant());
        batch.setProduct(product);
        batch.setAvailableQuantity(quantity);
        return batch;
    }
}
