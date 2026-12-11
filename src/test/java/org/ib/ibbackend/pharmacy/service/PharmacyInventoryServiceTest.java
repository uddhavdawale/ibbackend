package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.pharmacy.dto.PharmacyStockReceiptRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyBatchVerificationRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyCustomerReturnReleaseRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyExpiredBatchDisposalRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyStocktakeRequest;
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
    void batchListShowsLooseTabletsSeparatelyFromCompleteStrips() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants, mock(InventoryMovementRepository.class),
                users, mock(PharmacyStocktakeRepository.class));
        Tenant tenant = new Tenant();
        tenant.setId(7);
        tenant.setStoreType(StoreType.MEDICAL);
        User owner = new User();
        owner.setEmail("owner@example.com");
        owner.setRole("store_admin");
        owner.setTenant(tenant);
        Product product = product(9);
        product.setInventoryUnit("tablet");
        product.setPurchaseUnit("strip");
        product.setUnitsPerPurchaseUnit(12);
        PharmacyBatch batch = batch(product, 9);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(batches.searchTenantBatches(eq(7L), isNull(), eq(false), eq(false),
                isNull(), eq(false), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(batch)));
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        var result = service.listBatches(null, false, null, 0, 50).getContent().get(0);

        assertEquals(9, result.get("availableQuantity"));
        assertEquals("tablet", result.get("inventoryUnit"));
        assertEquals("strip", result.get("purchaseUnit"));
        assertEquals(0, result.get("fullPurchaseUnitQuantity"));
        assertEquals(9, result.get("looseInventoryUnitQuantity"));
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
                batches, batchMovements, products, tenants, movements, users,
                mock(PharmacyStocktakeRepository.class));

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
                mock(InventoryMovementRepository.class), users, mock(PharmacyStocktakeRepository.class));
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
                mock(InventoryMovementRepository.class), users, mock(PharmacyStocktakeRepository.class));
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

    @Test
    void reconcilesBatchAndProductQuantitiesWithAuditedMovements() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyStocktakeRepository stocktakes = mock(PharmacyStocktakeRepository.class);
        InventoryMovementRepository movements = mock(InventoryMovementRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants, movements, users, stocktakes);

        Tenant tenant = pharmacyTenant();
        User owner = owner(tenant);
        Product product = product(10);
        PharmacyBatch batch = batch(product, 10);
        batch.setId(21L);
        batch.setBatchNumber("COUNT-21");
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(tenants.getReferenceById(7L)).thenReturn(tenant);
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner));
        when(stocktakes.findByTenantIdAndIdempotencyKey(7L, "count-1")).thenReturn(Optional.empty());
        when(stocktakes.saveAndFlush(any())).thenAnswer(invocation -> {
            var stocktake = invocation.getArgument(0, org.ib.ibbackend.pharmacy.entity.PharmacyStocktake.class);
            stocktake.setId(91L);
            return stocktake;
        });
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(products.save(product)).thenReturn(product);
        when(batches.findByIdAndTenantId(21L, 7L)).thenReturn(Optional.of(batch));
        when(batches.findByIdAndTenantIdForUpdate(21L, 7L)).thenReturn(Optional.of(batch));
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(10L);
        when(batches.save(batch)).thenReturn(batch);
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        Map<String, Object> response = service.createStocktake(new PharmacyStocktakeRequest(
                "Closing count", List.of(new PharmacyStocktakeRequest.Item(21L, 10, 8))), "count-1");

        assertEquals(8, product.getQuantity());
        assertEquals(8, batch.getAvailableQuantity());
        assertEquals(-2, ((Map<?, ?>) ((List<?>) response.get("items")).get(0)).get("deltaQuantity"));
        verify(batchMovements).save(argThat(movement ->
                movement.getDeltaQuantity() == -2
                        && "PHARMACY_STOCKTAKE".equals(movement.getReferenceType())));
        verify(movements).save(argThat(movement ->
                movement.getDeltaQty() == -2
                        && movement.getMovementType() == InventoryMovement.MovementType.ADJUSTMENT));
    }

    @Test
    void rejectsStocktakeWhenExpectedQuantityIsStale() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyStocktakeRepository stocktakes = mock(PharmacyStocktakeRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants, mock(InventoryMovementRepository.class), users, stocktakes);

        Tenant tenant = pharmacyTenant();
        Product product = product(9);
        PharmacyBatch batch = batch(product, 9);
        batch.setId(21L);
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(tenants.getReferenceById(7L)).thenReturn(tenant);
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner(tenant)));
        when(stocktakes.findByTenantIdAndIdempotencyKey(7L, "stale-count")).thenReturn(Optional.empty());
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(batches.findByIdAndTenantId(21L, 7L)).thenReturn(Optional.of(batch));
        when(batches.findByIdAndTenantIdForUpdate(21L, 7L)).thenReturn(Optional.of(batch));
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        assertThrows(ResponseStatusException.class, () -> service.createStocktake(new PharmacyStocktakeRequest(
                "Closing count", List.of(new PharmacyStocktakeRequest.Item(21L, 10, 8))), "stale-count"));

        verify(stocktakes, never()).saveAndFlush(any());
        verify(batches, never()).save(any());
    }

    @Test
    void releasesInspectedCustomerReturnOnceAndLeavesProductTotalUnchanged() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants, mock(InventoryMovementRepository.class), users,
                mock(PharmacyStocktakeRepository.class));

        Tenant tenant = pharmacyTenant();
        Product product = product(10);
        PharmacyBatch source = batch(product, 3);
        source.setId(11L);
        source.setBatchNumber("ADJ-return");
        source.setLegacyBatch(true);
        source.setSaleable(false);
        PharmacyBatch target = batch(product, 0);
        target.setId(31L);
        target.setBatchNumber("LOT-NEW");
        target.setExpiryDate(LocalDate.now().plusDays(100));
        AtomicReference<PharmacyBatch> savedTarget = new AtomicReference<>();
        AtomicReference<PharmacyBatchMovement> releaseOut = new AtomicReference<>();
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner(tenant)));
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(batches.findByIdAndTenantId(11L, 7L)).thenReturn(Optional.of(source));
        when(batches.findByIdAndTenantIdForUpdate(11L, 7L)).thenReturn(Optional.of(source));
        when(batches.findByTenantIdAndProductIdAndBatchNumber(7L, 1L, "LOT-NEW"))
                .thenReturn(Optional.empty());
        when(batches.findByIdAndTenantId(31L, 7L))
                .thenAnswer(invocation -> Optional.ofNullable(savedTarget.get()).or(() -> Optional.of(target)));
        when(batches.save(any(PharmacyBatch.class))).thenAnswer(invocation -> {
            PharmacyBatch saved = invocation.getArgument(0);
            if (saved.getId() == null) saved.setId(31L);
            if (saved.getId().equals(31L)) savedTarget.set(saved);
            return saved;
        });
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(10L);
        when(batchMovements.findByTenantIdAndIdempotencyKey(7L, "release-1"))
                .thenAnswer(invocation -> Optional.ofNullable(releaseOut.get()));
        when(batchMovements.existsCustomerReturnMovementForBatch(7L, 11L)).thenReturn(true);
        when(batchMovements.save(any(PharmacyBatchMovement.class))).thenAnswer(invocation -> {
            PharmacyBatchMovement saved = invocation.getArgument(0);
            if ("CUSTOMER_RETURN_RELEASE_OUT".equals(saved.getMovementType())) {
                releaseOut.set(saved);
            }
            return saved;
        });
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));
        PharmacyCustomerReturnReleaseRequest request = new PharmacyCustomerReturnReleaseRequest(
                "LOT-NEW", LocalDate.now().plusDays(100), 2, "Packaging intact; checked by pharmacist");

        Map<String, Object> first = service.releaseCustomerReturnBatch(11L, request, "release-1");
        Map<String, Object> replay = service.releaseCustomerReturnBatch(11L, request, "release-1");

        assertEquals(1, source.getAvailableQuantity());
        assertEquals(2, savedTarget.get().getAvailableQuantity());
        assertEquals(10, product.getQuantity());
        assertEquals(false, first.get("idempotentReplay"));
        assertEquals(true, replay.get("idempotentReplay"));
        verify(batchMovements, times(2)).save(any(PharmacyBatchMovement.class));
        verify(products, never()).save(any());
    }

    @Test
    void disposesExpiredBatchWithAuditAndIdempotentReplay() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        InventoryMovementRepository movements = mock(InventoryMovementRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants, movements, users,
                mock(PharmacyStocktakeRepository.class));

        Tenant tenant = pharmacyTenant();
        Product product = product(4);
        PharmacyBatch batch = batch(product, 4);
        batch.setId(51L);
        batch.setBatchNumber("EXP-51");
        batch.setExpiryDate(LocalDate.now().minusDays(1));
        AtomicReference<PharmacyBatchMovement> storedDisposal = new AtomicReference<>();
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner(tenant)));
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(products.save(product)).thenReturn(product);
        when(batches.findByIdAndTenantId(51L, 7L)).thenReturn(Optional.of(batch));
        when(batches.findByIdAndTenantIdForUpdate(51L, 7L)).thenReturn(Optional.of(batch));
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(4L);
        when(batches.save(batch)).thenReturn(batch);
        when(batchMovements.findByTenantIdAndIdempotencyKey(7L, "dispose-51"))
                .thenAnswer(invocation -> Optional.ofNullable(storedDisposal.get()));
        when(batchMovements.save(any(PharmacyBatchMovement.class))).thenAnswer(invocation -> {
            PharmacyBatchMovement saved = invocation.getArgument(0);
            storedDisposal.set(saved);
            return saved;
        });
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));
        PharmacyExpiredBatchDisposalRequest request = new PharmacyExpiredBatchDisposalRequest(
                2, "APPROVED_DISPOSAL_PROVIDER", "Expired medicine removed from shelf", "WASTE-REF-9");

        Map<String, Object> first = service.disposeExpiredBatch(51L, request, "dispose-51");
        Map<String, Object> replay = service.disposeExpiredBatch(51L, request, "dispose-51");

        assertEquals(2, batch.getAvailableQuantity());
        assertEquals(false, batch.isSaleable());
        assertEquals(2, product.getQuantity());
        assertEquals(false, first.get("idempotentReplay"));
        assertEquals(true, replay.get("idempotentReplay"));
        assertEquals("EXPIRED_BATCH_DISPOSAL", storedDisposal.get().getReferenceType());
        assertEquals("WASTE-REF-9", storedDisposal.get().getReferenceId());
        verify(batchMovements, times(1)).save(any(PharmacyBatchMovement.class));
        verify(products, times(1)).save(product);
        verify(movements, times(1)).save(any());
    }

    @Test
    void rejectsExpiredDisposalForAStillInDateBatch() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants, mock(InventoryMovementRepository.class), users,
                mock(PharmacyStocktakeRepository.class));

        Tenant tenant = pharmacyTenant();
        Product product = product(3);
        PharmacyBatch batch = batch(product, 3);
        batch.setId(52L);
        batch.setExpiryDate(LocalDate.now().plusDays(1));
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner(tenant)));
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(batches.findByIdAndTenantId(52L, 7L)).thenReturn(Optional.of(batch));
        when(batches.findByIdAndTenantIdForUpdate(52L, 7L)).thenReturn(Optional.of(batch));
        when(batchMovements.findByTenantIdAndIdempotencyKey(7L, "not-expired")).thenReturn(Optional.empty());
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        assertThrows(ResponseStatusException.class, () -> service.disposeExpiredBatch(52L,
                new PharmacyExpiredBatchDisposalRequest(
                        1, "OTHER", "Testing validation", null), "not-expired"));

        verify(batches, never()).save(any());
        verify(products, never()).save(any());
    }

    @Test
    void deniesExpiredDisposalToCashierRole() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, mock(PharmacyBatchMovementRepository.class), mock(ProductRepository.class), tenants,
                mock(InventoryMovementRepository.class), users, mock(PharmacyStocktakeRepository.class));
        Tenant tenant = pharmacyTenant();
        User cashier = owner(tenant);
        cashier.setRole("cashier");
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(cashier));
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.disposeExpiredBatch(53L, new PharmacyExpiredBatchDisposalRequest(
                        1, "OTHER", "Test", null), "cashier-disposal"));

        assertEquals(403, exception.getStatusCode().value());
        verify(batches, never()).findByIdAndTenantId(anyLong(), anyLong());
    }

    @Test
    void recommendsOnlySaleableStockGapAndFlagsQuantityInconsistency() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants, mock(InventoryMovementRepository.class), users,
                mock(PharmacyStocktakeRepository.class));
        Tenant tenant = pharmacyTenant();
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner(tenant)));
        when(products.findPharmacyReplenishmentCandidates(eq(7L), any(LocalDate.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(
                        replenishmentCandidate(1L, 10, 12, 12L, 4L),
                        replenishmentCandidate(2L, 10, 10, 9L, 1L))));
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        var result = service.listReplenishmentRecommendations(0, 50);

        assertEquals(2, result.getTotalElements());
        assertEquals(6, result.getContent().get(0).get("suggestedOrderQuantity"));
        assertEquals(true, result.getContent().get(0).get("inventoryConsistent"));
        assertEquals(0, result.getContent().get(1).get("suggestedOrderQuantity"));
        assertEquals(true, result.getContent().get(1).get("reviewRequired"));
        verify(products).findPharmacyReplenishmentCandidates(eq(7L), any(LocalDate.class), any(Pageable.class));
    }

    @Test
    void forecastUsesRecentSalesAndOpenOrdersAndSuppressesInconsistentSuggestions() {
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyInventoryService service = new PharmacyInventoryService(
                batches, batchMovements, products, tenants, mock(InventoryMovementRepository.class), users,
                mock(PharmacyStocktakeRepository.class));
        Tenant tenant = pharmacyTenant();
        when(tenants.findById(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(owner(tenant)));
        when(products.findPharmacyReplenishmentForecastCandidates(
                eq(7L), any(LocalDate.class), any(Instant.class), eq(14), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(
                        forecastCandidate(1L, 10, 4, 4L, 3L, 28L, 2L, 14L),
                        forecastCandidate(2L, 10, 3, 5L, 3L, 28L, 0L, 14L))));
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        var result = service.listReplenishmentForecast(14, 0, 50);

        assertEquals(9L, result.getContent().get(0).get("suggestedOrderQuantity"));
        assertEquals(0L, result.getContent().get(1).get("suggestedOrderQuantity"));
        assertEquals(true, result.getContent().get(1).get("reviewRequired"));
    }

    private Tenant pharmacyTenant() {
        Tenant tenant = new Tenant();
        tenant.setId(7);
        tenant.setStoreType(StoreType.PHARMACY);
        return tenant;
    }

    private User owner(Tenant tenant) {
        User owner = new User();
        owner.setEmail("owner@example.com");
        owner.setRole("store_admin");
        owner.setTenant(tenant);
        return owner;
    }

    private PharmacyReplenishmentCandidate replenishmentCandidate(Long productId, int minimumStock,
                                                                   int productQuantity, long batchQuantity,
                                                                   long saleableQuantity) {
        return new PharmacyReplenishmentCandidate() {
            public Long getProductId() { return productId; }
            public String getProductName() { return "Medicine " + productId; }
            public String getSku() { return "SKU-" + productId; }
            public Integer getMinimumStock() { return minimumStock; }
            public Integer getProductQuantity() { return productQuantity; }
            public Long getBatchQuantity() { return batchQuantity; }
            public Long getSaleableQuantity() { return saleableQuantity; }
            public Long getUnitsSoldLast30Days() { return 0L; }
            public Long getOpenOrderQuantity() { return 0L; }
            public Long getTargetStock() { return (long) minimumStock; }
        };
    }

    private PharmacyReplenishmentCandidate forecastCandidate(Long productId, int minimumStock,
                                                               int productQuantity, long batchQuantity,
                                                               long saleableQuantity, long unitsSold,
                                                               long openOrders, long targetStock) {
        return new PharmacyReplenishmentCandidate() {
            public Long getProductId() { return productId; }
            public String getProductName() { return "Medicine " + productId; }
            public String getSku() { return "SKU-" + productId; }
            public Integer getMinimumStock() { return minimumStock; }
            public Integer getProductQuantity() { return productQuantity; }
            public Long getBatchQuantity() { return batchQuantity; }
            public Long getSaleableQuantity() { return saleableQuantity; }
            public Long getUnitsSoldLast30Days() { return unitsSold; }
            public Long getOpenOrderQuantity() { return openOrders; }
            public Long getTargetStock() { return targetStock; }
        };
    }

    private PharmacyInventoryService service(PharmacyBatchRepository batches,
                                               PharmacyBatchMovementRepository batchMovements,
                                               ProductRepository products) {
        return new PharmacyInventoryService(batches, batchMovements, products,
                mock(TenantRepository.class), mock(InventoryMovementRepository.class),
                mock(UserRepository.class), mock(PharmacyStocktakeRepository.class));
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
