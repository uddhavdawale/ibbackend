package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.dto.PharmacyPurchaseReceiveRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacySupplierReturnRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacySupplierPaymentRequest;
import org.ib.ibbackend.pharmacy.entity.*;
import org.ib.ibbackend.pharmacy.repository.*;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PharmacyProcurementServiceTest {
    private final PharmacySupplierRepository suppliers = mock(PharmacySupplierRepository.class);
    private final PharmacyPurchaseOrderRepository orders = mock(PharmacyPurchaseOrderRepository.class);
    private final PharmacyPurchaseOrderItemRepository orderItems = mock(PharmacyPurchaseOrderItemRepository.class);
    private final PharmacyPurchaseReceiptRepository receipts = mock(PharmacyPurchaseReceiptRepository.class);
    private final PharmacyPurchaseReceiptItemRepository receiptItems =
            mock(PharmacyPurchaseReceiptItemRepository.class);
    private final PharmacySupplierPaymentRepository payments = mock(PharmacySupplierPaymentRepository.class);
    private final PharmacySupplierReturnRepository returns = mock(PharmacySupplierReturnRepository.class);
    private final PharmacySupplierReturnItemRepository returnItems =
            mock(PharmacySupplierReturnItemRepository.class);
    private final PharmacyBatchRepository batches = mock(PharmacyBatchRepository.class);
    private final PharmacyBatchMovementRepository batchMovements = mock(PharmacyBatchMovementRepository.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final InventoryMovementRepository inventoryMovements = mock(InventoryMovementRepository.class);

    private final PharmacyProcurementService service = new PharmacyProcurementService(
            suppliers, orders, orderItems, receipts, receiptItems, payments, returns, returnItems,
            batches, batchMovements, products, tenants, users, inventoryMovements);

    @AfterEach
    void clearContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void supplierReceiptAddsStockOnceAndReplaysByIdempotencyKey() {
        Tenant tenant = pharmacyTenant();
        User user = inventoryManager(tenant);
        Product product = product(tenant, 0);
        PharmacySupplier supplier = supplier(tenant);
        PharmacyPurchaseOrder order = order(tenant, supplier, product);
        PharmacyPurchaseOrderItem item = order.getItems().get(0);
        PharmacyBatch batch = new PharmacyBatch();
        AtomicReference<PharmacyPurchaseReceipt> storedReceipt = new AtomicReference<>();
        authenticate(tenant, user);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        when(orders.findByIdAndTenantIdForUpdate(12L, 7L)).thenReturn(Optional.of(order));
        when(receipts.findByTenantIdAndIdempotencyKey(7L, "grn-retry"))
                .thenAnswer(invocation -> Optional.ofNullable(storedReceipt.get()));
        when(receipts.save(any(PharmacyPurchaseReceipt.class))).thenAnswer(invocation -> {
            PharmacyPurchaseReceipt saved = invocation.getArgument(0);
            saved.setId(41L);
            storedReceipt.set(saved);
            return saved;
        });
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(0L);
        when(batches.findByTenantIdAndProductIdAndBatchNumber(7L, 1L, "LOT-1"))
                .thenReturn(Optional.empty());
        when(batches.save(any(PharmacyBatch.class))).thenAnswer(invocation -> {
            PharmacyBatch saved = invocation.getArgument(0);
            saved.setId(31L);
            return saved;
        });
        when(products.save(product)).thenReturn(product);

        var request = new PharmacyPurchaseReceiveRequest(null, List.of(
                new PharmacyPurchaseReceiveRequest.Item(
                        item.getId(), "LOT-1", LocalDate.now().plusDays(100), 8)));
        var first = service.receivePurchase(12L, request, "grn-retry");
        var replay = service.receivePurchase(12L, request, "grn-retry");

        assertEquals(8, product.getQuantity());
        assertEquals(8, item.getReceivedQuantity());
        assertEquals("RECEIVED", order.getStatus());
        assertEquals(false, first.get("idempotentReplay"));
        assertEquals(true, replay.get("idempotentReplay"));
        verify(products, times(1)).save(product);
        verify(batches, times(1)).save(any(PharmacyBatch.class));
        verify(batchMovements, times(1)).save(any(PharmacyBatchMovement.class));
        verify(inventoryMovements, times(1)).save(any(InventoryMovement.class));
    }

    @Test
    void supplierPaymentIsBoundedByInvoiceBalance() {
        Tenant tenant = pharmacyTenant();
        User user = inventoryManager(tenant);
        PharmacyPurchaseOrder order = order(tenant, supplier(tenant), product(tenant, 0));
        order.setInvoiceAmount(new BigDecimal("100.00"));
        authenticate(tenant, user);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        when(orders.findByIdAndTenantIdForUpdate(12L, 7L)).thenReturn(Optional.of(order));
        when(payments.findByTenantIdAndIdempotencyKey(7L, "payment-1")).thenReturn(Optional.empty());
        when(payments.sumPaymentsByOrder(7L, 12L)).thenReturn(new BigDecimal("60.00"));
        when(returnItems.sumCreditsByOrder(7L, 12L)).thenReturn(BigDecimal.ZERO);

        assertThrows(ResponseStatusException.class, () -> service.paySupplier(12L,
                new PharmacySupplierPaymentRequest(new BigDecimal("41.00"), "UPI", null), "payment-1"));

        verify(payments, never()).save(any(PharmacySupplierPayment.class));
    }

    @Test
    void supplierPayablesSummarizeInvoicesPaymentsAndCreditNotes() {
        Tenant tenant = pharmacyTenant();
        User user = inventoryManager(tenant);
        PharmacySupplier supplier = supplier(tenant);
        authenticate(tenant, user);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        when(suppliers.findByIdAndTenantId(3L, 7L)).thenReturn(Optional.of(supplier));
        when(orders.sumInvoicedBySupplier(7L, 3L)).thenReturn(new BigDecimal("100.00"));
        when(payments.sumPaymentsBySupplier(7L, 3L)).thenReturn(new BigDecimal("65.00"));
        when(returnItems.sumCreditsBySupplier(7L, 3L)).thenReturn(new BigDecimal("5.00"));

        var result = service.getSupplierPayables(3L);

        assertEquals(new BigDecimal("100.00"), result.get("invoiceAmount"));
        assertEquals(new BigDecimal("65.00"), result.get("paidAmount"));
        assertEquals(new BigDecimal("5.00"), result.get("creditAmount"));
        assertEquals(new BigDecimal("30.00"), result.get("outstandingAmount"));
        assertEquals(new BigDecimal("0.00"), result.get("supplierCredit"));
    }

    @Test
    void supplierReturnRemovesTheSpecificBatchAndCreatesSupplierCredit() {
        Tenant tenant = pharmacyTenant();
        User user = inventoryManager(tenant);
        Product product = product(tenant, 8);
        PharmacySupplier supplier = supplier(tenant);
        PharmacyPurchaseOrder order = order(tenant, supplier, product);
        order.setInvoiceAmount(new BigDecimal("100.00"));
        PharmacyPurchaseOrderItem item = order.getItems().get(0);
        item.setReceivedQuantity(8);
        item.setTaxRate(new BigDecimal("5.00"));
        PharmacyBatch batch = new PharmacyBatch();
        batch.setId(31L);
        batch.setTenant(tenant);
        batch.setProduct(product);
        batch.setBatchNumber("LOT-1");
        batch.setAvailableQuantity(8);
        batch.setSaleable(true);
        authenticate(tenant, user);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        when(orders.findByIdAndTenantIdForUpdate(12L, 7L)).thenReturn(Optional.of(order));
        when(returns.findByTenantIdAndIdempotencyKey(7L, "return-1")).thenReturn(Optional.empty());
        when(receiptItems.sumQuantityByOrderItemAndBatch(22L, 31L)).thenReturn(8L);
        when(returnItems.sumQuantityByOrderItemAndBatch(22L, 31L)).thenReturn(0L);
        when(returnItems.sumCreditsByOrder(7L, 12L))
                .thenReturn(BigDecimal.ZERO, new BigDecimal("5.25"));
        when(payments.sumPaymentsByOrder(7L, 12L)).thenReturn(BigDecimal.ZERO);
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(batches.sumQuantityByTenantAndProduct(7L, 1L)).thenReturn(8L);
        when(batches.findByIdAndTenantIdForUpdate(31L, 7L)).thenReturn(Optional.of(batch));
        when(products.save(product)).thenReturn(product);
        when(batches.save(batch)).thenReturn(batch);
        when(returns.save(any(PharmacySupplierReturn.class))).thenAnswer(invocation -> {
            PharmacySupplierReturn saved = invocation.getArgument(0);
            saved.setId(77L);
            return saved;
        });

        var result = service.returnToSupplier(12L, new PharmacySupplierReturnRequest(
                "CN-1", "Damaged packs", List.of(
                new PharmacySupplierReturnRequest.Item(22L, 31L, 2))), "return-1");

        assertEquals(6, product.getQuantity());
        assertEquals(6, batch.getAvailableQuantity());
        assertEquals(2, item.getReturnedQuantity());
        assertEquals(new BigDecimal("5.25"), result.get("creditAmount"));
        verify(batchMovements).save(argThat(movement ->
                movement.getDeltaQuantity() == -2 && "SUPPLIER_RETURN".equals(movement.getMovementType())));
        verify(inventoryMovements).save(argThat(movement ->
                movement.getMovementType() == InventoryMovement.MovementType.RETURN
                        && movement.getDeltaQty() == -2));
    }

    private Tenant pharmacyTenant() {
        Tenant tenant = new Tenant();
        tenant.setId(7);
        tenant.setStoreType(StoreType.MEDICAL);
        return tenant;
    }

    private User inventoryManager(Tenant tenant) {
        User user = new User();
        user.setEmail("manager@example.com");
        user.setRole("inventory_manager");
        user.setTenant(tenant);
        return user;
    }

    private Product product(Tenant tenant, int quantity) {
        Product product = new Product();
        product.setId(1L);
        product.setTenant(tenant);
        product.setQuantity(quantity);
        product.setName("Medicine");
        product.setSku("MED-1");
        return product;
    }

    private PharmacySupplier supplier(Tenant tenant) {
        PharmacySupplier supplier = new PharmacySupplier();
        supplier.setId(3L);
        supplier.setTenant(tenant);
        supplier.setName("Supplier One");
        return supplier;
    }

    private PharmacyPurchaseOrder order(Tenant tenant, PharmacySupplier supplier, Product product) {
        PharmacyPurchaseOrder order = new PharmacyPurchaseOrder();
        order.setId(12L);
        order.setTenant(tenant);
        order.setSupplier(supplier);
        order.setPurchaseOrderNumber("PO-12");
        PharmacyPurchaseOrderItem item = new PharmacyPurchaseOrderItem();
        item.setId(22L);
        item.setProduct(product);
        item.setOrderedQuantity(8);
        item.setReceivedQuantity(0);
        item.setReturnedQuantity(0);
        item.setUnitCost(new BigDecimal("2.50"));
        item.setTaxRate(new BigDecimal("0.00"));
        order.addItem(item);
        return order;
    }

    private void authenticate(Tenant tenant, User user) {
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user.getEmail(), null, List.of()));
    }
}
