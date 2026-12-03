package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Organization;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.dto.PharmacyStockTransferCreateRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyStockTransferReceiveRequest;
import org.ib.ibbackend.pharmacy.entity.*;
import org.ib.ibbackend.pharmacy.repository.*;
import org.ib.ibbackend.repository.InventoryMovementRepository;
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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PharmacyStockTransferServiceTest {
    @AfterEach
    void clearContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void dispatchesAndReceivesTransferWithBatchAndProductLedgers() {
        var transfers = mock(PharmacyStockTransferRepository.class);
        var batches = mock(PharmacyBatchRepository.class);
        var batchMovements = mock(PharmacyBatchMovementRepository.class);
        var products = mock(ProductRepository.class);
        var tenants = mock(TenantRepository.class);
        var users = mock(UserRepository.class);
        var inventoryMovements = mock(InventoryMovementRepository.class);
        var service = new PharmacyStockTransferService(
                transfers, batches, batchMovements, products, tenants, users, inventoryMovements);

        Organization organization = new Organization();
        organization.setId(3L);
        Tenant source = tenant(7, organization);
        Tenant destination = tenant(8, organization);
        User sourceManager = manager("source@example.com", source);
        User destinationManager = manager("destination@example.com", destination);
        Product sourceProduct = product(1L, source, 4);
        Product destinationProduct = product(2L, destination, 0);
        PharmacyBatch sourceBatch = batch(10L, source, sourceProduct, 4);

        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(source));
        when(tenants.findByIdForInventoryRead(8L)).thenReturn(Optional.of(destination));
        when(users.findByEmail("source@example.com")).thenReturn(Optional.of(sourceManager));
        when(users.findByEmail("destination@example.com")).thenReturn(Optional.of(destinationManager));
        when(batches.findByIdAndTenantId(10L, 7L)).thenReturn(Optional.of(sourceBatch));
        when(products.findBySkuAndTenantId("MED-1", 8L)).thenReturn(Optional.of(destinationProduct));
        when(transfers.findBySourceTenantIdAndIdempotencyKey(7L, "transfer-1"))
                .thenReturn(Optional.empty());
        when(transfers.saveAndFlush(any())).thenAnswer(invocation -> {
            PharmacyStockTransfer transfer = invocation.getArgument(0);
            transfer.setId(20L);
            transfer.getItems().forEach(item -> item.setId(30L));
            storedTransfer.set(transfer);
            return transfer;
        });
        when(transfers.findByIdAndParticipatingTenantForUpdate(20L, 7L))
                .thenAnswer(invocation -> Optional.of(storedTransfer.get()));
        when(transfers.findByIdAndParticipatingTenantForUpdate(20L, 8L))
                .thenAnswer(invocation -> Optional.of(storedTransfer.get()));
        when(transfers.findByIdAndParticipatingTenant(20L, 7L))
                .thenAnswer(invocation -> Optional.of(storedTransfer.get()));
        when(transfers.findByIdAndParticipatingTenant(20L, 8L))
                .thenAnswer(invocation -> Optional.of(storedTransfer.get()));
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(sourceProduct));
        when(products.findBySkuAndTenantIdForUpdate("MED-1", 8L))
                .thenReturn(Optional.of(destinationProduct));
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(4L);
        when(batches.sumQuantityByTenantAndProduct(8L, 2L)).thenReturn(0L);
        when(batches.findByIdAndTenantIdForUpdate(10L, 7L)).thenReturn(Optional.of(sourceBatch));
        when(batches.findByTenantProductAndBatchNumberForUpdate(8L, 2L, "B-10"))
                .thenReturn(Optional.empty());
        when(batches.save(any(PharmacyBatch.class))).thenAnswer(invocation -> {
            PharmacyBatch saved = invocation.getArgument(0);
            if (saved.getId() == null) saved.setId(110L);
            return saved;
        });
        when(products.save(any(Product.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(batchMovements.save(any(PharmacyBatchMovement.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(authentication("source@example.com"));
        var created = service.createTransfer(new PharmacyStockTransferCreateRequest(
                8L, List.of(new PharmacyStockTransferCreateRequest.Item(10L, 2))), "transfer-1");
        PharmacyStockTransfer transfer = storedTransfer.get();
        assertEquals("REQUESTED", created.get("status").toString());

        service.dispatchTransfer(20L);
        assertEquals(2, sourceBatch.getAvailableQuantity());
        assertEquals(2, sourceProduct.getQuantity());
        assertEquals(PharmacyStockTransfer.Status.IN_TRANSIT, transfer.getStatus());

        TenantContext.setCurrentTenant(8L);
        SecurityContextHolder.getContext().setAuthentication(authentication("destination@example.com"));
        assertThrows(ResponseStatusException.class, () -> service.receiveTransfer(20L,
                new PharmacyStockTransferReceiveRequest(
                        List.of(new PharmacyStockTransferReceiveRequest.Item(30L, 1, null)))));
        var received = service.receiveTransfer(20L, new PharmacyStockTransferReceiveRequest(
                List.of(new PharmacyStockTransferReceiveRequest.Item(30L, 2, null))));

        assertEquals("RECEIVED", received.get("status").toString());
        assertEquals(2, destinationProduct.getQuantity());
        assertEquals(2, transfer.getItems().get(0).getDestinationBatch().getAvailableQuantity());
        verify(batchMovements, times(2)).save(any(PharmacyBatchMovement.class));
        verify(inventoryMovements, times(2)).save(any(InventoryMovement.class));
    }

    private final java.util.concurrent.atomic.AtomicReference<PharmacyStockTransfer> storedTransfer =
            new java.util.concurrent.atomic.AtomicReference<>();

    private Tenant tenant(int id, Organization organization) {
        Tenant tenant = new Tenant();
        tenant.setId(id);
        tenant.setStoreType(StoreType.PHARMACY);
        tenant.setOrganization(organization);
        return tenant;
    }

    private User manager(String email, Tenant tenant) {
        User user = new User();
        user.setEmail(email);
        user.setRole("store_manager");
        user.setTenant(tenant);
        return user;
    }

    private Product product(Long id, Tenant tenant, int quantity) {
        Product product = new Product();
        product.setId(id);
        product.setTenant(tenant);
        product.setSku("MED-1");
        product.setName("Medicine");
        product.setQuantity(quantity);
        return product;
    }

    private PharmacyBatch batch(Long id, Tenant tenant, Product product, int quantity) {
        PharmacyBatch batch = new PharmacyBatch();
        batch.setId(id);
        batch.setTenant(tenant);
        batch.setProduct(product);
        batch.setBatchNumber("B-10");
        batch.setExpiryDate(LocalDate.now().plusDays(100));
        batch.setAvailableQuantity(quantity);
        batch.setSaleable(true);
        return batch;
    }

    private UsernamePasswordAuthenticationToken authentication(String email) {
        return new UsernamePasswordAuthenticationToken(email, null, List.of());
    }
}
