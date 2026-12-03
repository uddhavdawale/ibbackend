package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.Product;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PharmacyExpiryActionServiceTest {

    @AfterEach
    void clearRequestContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void createsExpiryActionForSameTenantInventoryAssignee() {
        PharmacyExpiryActionRepository actions = mock(PharmacyExpiryActionRepository.class);
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyExpiryActionService service = new PharmacyExpiryActionService(actions, batches, tenants, users);

        Tenant tenant = pharmacyTenant();
        User actor = user(1L, tenant, "store_admin");
        User assignee = user(2L, tenant, "inventory_manager");
        PharmacyBatch batch = batch(tenant);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("admin@example.com")).thenReturn(Optional.of(actor));
        when(users.findByIdAndTenant_IdForUpdate(2L, 7)).thenReturn(Optional.of(assignee));
        when(batches.findByIdAndTenantIdForUpdate(10L, 7L)).thenReturn(Optional.of(batch));
        when(actions.existsByTenantIdAndBatchIdAndStatusIn(eq(7L), eq(10L), anyCollection()))
                .thenReturn(false);
        when(actions.saveAndFlush(any(PharmacyExpiryAction.class))).thenAnswer(invocation -> {
            PharmacyExpiryAction saved = invocation.getArgument(0);
            saved.setId(31L);
            return saved;
        });
        authenticate();

        var result = service.createAction(new PharmacyExpiryActionCreateRequest(
                10L, 2L, LocalDate.now().plusDays(20), "Check stock rotation plan"));

        assertEquals(31L, result.get("id"));
        assertEquals(2L, result.get("assignedUserId"));
        assertEquals(PharmacyExpiryActionStatus.OPEN, result.get("status"));
        assertEquals(0L, result.get("version"));
        verify(actions).saveAndFlush(any(PharmacyExpiryAction.class));
    }

    @Test
    void refusesToAssignExpiryActionToUserFromAnotherTenant() {
        PharmacyExpiryActionRepository actions = mock(PharmacyExpiryActionRepository.class);
        PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyExpiryActionService service = new PharmacyExpiryActionService(actions, batches, tenants, users);

        Tenant tenant = pharmacyTenant();
        PharmacyBatch batch = batch(tenant);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("admin@example.com")).thenReturn(Optional.of(user(1L, tenant, "store_admin")));
        when(batches.findByIdAndTenantIdForUpdate(10L, 7L)).thenReturn(Optional.of(batch));
        when(actions.existsByTenantIdAndBatchIdAndStatusIn(eq(7L), eq(10L), anyCollection()))
                .thenReturn(false);
        when(users.findByIdAndTenant_IdForUpdate(99L, 7)).thenReturn(Optional.empty());
        authenticate();

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.createAction(new PharmacyExpiryActionCreateRequest(
                        10L, 99L, LocalDate.now().plusDays(20), "Check near-expiry stock")));

        assertEquals(400, exception.getStatusCode().value());
        verify(actions, never()).saveAndFlush(any());
    }

    @Test
    void rejectsExpiryActionUpdateWhenVersionIsStale() {
        PharmacyExpiryActionRepository actions = mock(PharmacyExpiryActionRepository.class);
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyExpiryActionService service = new PharmacyExpiryActionService(
                actions, mock(PharmacyBatchRepository.class), tenants, users);

        Tenant tenant = pharmacyTenant();
        User actor = user(1L, tenant, "store_admin");
        PharmacyExpiryAction action = new PharmacyExpiryAction();
        action.setId(31L);
        action.setTenant(tenant);
        action.setBatch(batch(tenant));
        action.setCreatedBy(actor);
        action.setUpdatedBy(actor);
        action.setDueDate(LocalDate.now().plusDays(20));
        action.setNote("Check near-expiry stock");
        action.setVersion(2L);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("admin@example.com")).thenReturn(Optional.of(actor));
        when(actions.findByIdAndTenantIdForUpdate(31L, 7L)).thenReturn(Optional.of(action));
        authenticate();

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.updateAction(31L, new PharmacyExpiryActionUpdateRequest(
                        1L, null, LocalDate.now().plusDays(20), PharmacyExpiryActionStatus.IN_PROGRESS,
                        "Assigned to another manager")));

        assertEquals(409, exception.getStatusCode().value());
        verify(actions, never()).saveAndFlush(any());
    }

    @Test
    void deniesExpiryActionManagementToCashier() {
        PharmacyExpiryActionRepository actions = mock(PharmacyExpiryActionRepository.class);
        Tenant tenant = pharmacyTenant();
        User cashier = user(1L, tenant, "cashier");
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyExpiryActionService service = new PharmacyExpiryActionService(
                actions, mock(PharmacyBatchRepository.class), tenants, users);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("admin@example.com")).thenReturn(Optional.of(cashier));
        authenticate();

        ResponseStatusException exception = assertThrows(ResponseStatusException.class,
                () -> service.listActions(null, null, null, null, 0, 50));

        assertEquals(403, exception.getStatusCode().value());
        verify(actions, never()).searchTenantActions(anyLong(), any(), anyBoolean(), any(),
                anyBoolean(), any(), any(), any());
    }

    @Test
    void returnsOnDemandDueRemindersForOpenWorkOnly() {
        PharmacyExpiryActionRepository actions = mock(PharmacyExpiryActionRepository.class);
        Tenant tenant = pharmacyTenant();
        TenantRepository tenants = mock(TenantRepository.class);
        UserRepository users = mock(UserRepository.class);
        PharmacyExpiryActionService service = new PharmacyExpiryActionService(
                actions, mock(PharmacyBatchRepository.class), tenants, users);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail("admin@example.com")).thenReturn(Optional.of(user(1L, tenant, "store_admin")));
        when(actions.findDueReminderActions(eq(7L), anyCollection(),
                eq(LocalDate.now().plusDays(7)), any(Pageable.class))).thenReturn(Page.empty());
        authenticate();

        var result = service.listDueReminders(7, 0, 50);

        assertEquals(0, result.getTotalElements());
        verify(actions).findDueReminderActions(eq(7L), anyCollection(),
                eq(LocalDate.now().plusDays(7)), any(Pageable.class));
    }

    private void authenticate() {
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin@example.com", null, List.of()));
    }

    private Tenant pharmacyTenant() {
        Tenant tenant = new Tenant();
        tenant.setId(7);
        tenant.setStoreType(StoreType.PHARMACY);
        return tenant;
    }

    private User user(Long id, Tenant tenant, String role) {
        User user = new User();
        user.setId(id);
        user.setEmail("admin@example.com");
        user.setRole(role);
        user.setTenant(tenant);
        return user;
    }

    private PharmacyBatch batch(Tenant tenant) {
        Product product = new Product();
        product.setId(51L);
        product.setName("Test medicine");
        product.setSku("TEST-51");
        product.setTenant(tenant);
        PharmacyBatch batch = new PharmacyBatch();
        batch.setId(10L);
        batch.setTenant(tenant);
        batch.setProduct(product);
        batch.setBatchNumber("BATCH-10");
        batch.setExpiryDate(LocalDate.now().plusDays(45));
        batch.setAvailableQuantity(4);
        batch.setSaleable(true);
        return batch;
    }
}
