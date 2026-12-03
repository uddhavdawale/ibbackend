package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.dto.PharmacyRecallCreateRequest;
import org.ib.ibbackend.pharmacy.entity.*;
import org.ib.ibbackend.pharmacy.repository.*;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class PharmacyRecallServiceTest {
    @AfterEach
    void clearContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void opensRecallHoldWithoutChangingStockBalances() {
        TestContext context = new TestContext();
        Product product = new Product();
        product.setId(1L);
        product.setName("Medicine");
        product.setSku("MED-1");
        product.setQuantity(5);
        product.setTenant(context.tenant);
        PharmacyBatch batch = new PharmacyBatch();
        batch.setId(9L);
        batch.setTenant(context.tenant);
        batch.setProduct(product);
        batch.setBatchNumber("B-9");
        batch.setExpiryDate(LocalDate.now().plusDays(100));
        batch.setAvailableQuantity(5);
        batch.setSaleable(true);
        when(context.products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(context.batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(5L);
        when(context.batches.findByIdAndTenantIdForUpdate(9L, 7L)).thenReturn(Optional.of(batch));
        when(context.recalls.saveAndFlush(any())).thenAnswer(invocation -> {
            PharmacyRecall recall = invocation.getArgument(0);
            recall.setId(15L);
            return recall;
        });

        context.service.createRecall(new PharmacyRecallCreateRequest(
                1L, "RECALL-2026-1", "Manufacturer notice", List.of(9L)), "recall-1");

        assertEquals(false, batch.isSaleable());
        assertEquals(5, batch.getAvailableQuantity());
        assertEquals(5, product.getQuantity());
        verify(context.movements).save(argThat(movement ->
                movement.getMovementType().equals("RECALL_HOLD")
                        && movement.getDeltaQuantity() == 0
                        && movement.getBeforeQuantity().equals(movement.getAfterQuantity())));
        verify(context.recallBatches).save(any(PharmacyRecallBatch.class));
    }

    @Test
    void refusesToPlaceRecallWhenProductAndBatchTotalsDiffer() {
        TestContext context = new TestContext();
        Product product = new Product();
        product.setId(1L);
        product.setQuantity(5);
        when(context.products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(context.batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(4L);

        assertThrows(ResponseStatusException.class, () -> context.service.createRecall(
                new PharmacyRecallCreateRequest(1L, "RECALL-2026-2", "Notice", List.of(9L)), "recall-2"));

        verify(context.batches, never()).findByIdAndTenantIdForUpdate(anyLong(), anyLong());
        verify(context.movements, never()).save(any());
    }

    @Test
    void releasesClearedUnexpiredBatchAndResolvesRecall() {
        TestContext context = new TestContext();
        RecallReleaseState state = recallReleaseState(context, LocalDate.now().plusDays(10));
        when(context.recalls.findByIdAndTenantIdForUpdate(15L, 7L)).thenReturn(Optional.of(state.recall));
        when(context.recallBatches.findByIdAndRecallAndTenantForUpdate(21L, 15L, 7L))
                .thenReturn(Optional.of(state.recallBatch));
        when(context.batches.findByIdAndTenantIdForUpdate(9L, 7L)).thenReturn(Optional.of(state.batch));
        when(context.recallBatches.countByRecallIdAndStatus(15L, PharmacyRecallBatch.Status.HELD))
                .thenReturn(0L);

        context.service.releaseRecallBatch(15L, 21L);

        assertEquals(true, state.batch.isSaleable());
        assertEquals(PharmacyRecallBatch.Status.RELEASED, state.recallBatch.getStatus());
        assertEquals(PharmacyRecall.Status.RESOLVED, state.recall.getStatus());
        verify(context.movements).save(argThat(movement ->
                movement.getMovementType().equals("RECALL_HOLD_RELEASE")
                        && movement.getDeltaQuantity() == 0));
    }

    @Test
    void doesNotReleaseExpiredStockFromRecall() {
        TestContext context = new TestContext();
        RecallReleaseState state = recallReleaseState(context, LocalDate.now().minusDays(1));
        when(context.recalls.findByIdAndTenantIdForUpdate(15L, 7L)).thenReturn(Optional.of(state.recall));
        when(context.recallBatches.findByIdAndRecallAndTenantForUpdate(21L, 15L, 7L))
                .thenReturn(Optional.of(state.recallBatch));
        when(context.batches.findByIdAndTenantIdForUpdate(9L, 7L)).thenReturn(Optional.of(state.batch));

        assertThrows(ResponseStatusException.class, () -> context.service.releaseRecallBatch(15L, 21L));

        assertEquals(false, state.batch.isSaleable());
        assertEquals(PharmacyRecallBatch.Status.HELD, state.recallBatch.getStatus());
        verify(context.movements, never()).save(any());
    }

    private RecallReleaseState recallReleaseState(TestContext context, LocalDate expiryDate) {
        Product product = new Product();
        product.setId(1L);
        product.setName("Medicine");
        product.setSku("MED-1");
        product.setTenant(context.tenant);
        PharmacyBatch batch = new PharmacyBatch();
        batch.setId(9L);
        batch.setTenant(context.tenant);
        batch.setProduct(product);
        batch.setBatchNumber("B-9");
        batch.setExpiryDate(expiryDate);
        batch.setAvailableQuantity(5);
        batch.setSaleable(false);
        PharmacyRecall recall = new PharmacyRecall();
        recall.setId(15L);
        recall.setTenant(context.tenant);
        recall.setProduct(product);
        recall.setRecallReference("RECALL-2026-3");
        recall.setReason("Manufacturer notice");
        PharmacyRecallBatch recallBatch = new PharmacyRecallBatch();
        recallBatch.setRecall(recall);
        recallBatch.setBatch(batch);
        recallBatch.setStatus(PharmacyRecallBatch.Status.HELD);
        return new RecallReleaseState(recall, recallBatch, batch);
    }

    private record RecallReleaseState(PharmacyRecall recall, PharmacyRecallBatch recallBatch,
                                      PharmacyBatch batch) { }

    private static final class TestContext {
        final PharmacyRecallRepository recalls = mock(PharmacyRecallRepository.class);
        final PharmacyRecallBatchRepository recallBatches = mock(PharmacyRecallBatchRepository.class);
        final PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        final PharmacyBatchMovementRepository movements = mock(PharmacyBatchMovementRepository.class);
        final ProductRepository products = mock(ProductRepository.class);
        final TenantRepository tenants = mock(TenantRepository.class);
        final UserRepository users = mock(UserRepository.class);
        final Tenant tenant = new Tenant();
        final User user = new User();
        final PharmacyRecallService service = new PharmacyRecallService(
                recalls, recallBatches, batches, movements, products, tenants, users);

        TestContext() {
            tenant.setId(7);
            tenant.setStoreType(StoreType.PHARMACY);
            user.setTenant(tenant);
            user.setId(99L);
            user.setEmail("owner@example.com");
            user.setRole("store_admin");
            when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
            when(users.findByEmail("owner@example.com")).thenReturn(Optional.of(user));
            when(recalls.existsByTenantIdAndRecallReference(anyLong(), anyString())).thenReturn(false);
            when(recalls.findByTenantIdAndIdempotencyKey(anyLong(), anyString())).thenReturn(Optional.empty());
            TenantContext.setCurrentTenant(7L);
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));
        }
    }
}
