package org.ib.ibbackend.retail.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.repository.InventoryMovementRepository;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.retail.dto.*;
import org.ib.ibbackend.retail.entity.*;
import org.ib.ibbackend.retail.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.PageImpl;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RetailProcurementServiceTest {
    private final RetailSupplierRepository suppliers = mock(RetailSupplierRepository.class);
    private final RetailPurchaseOrderRepository orders = mock(RetailPurchaseOrderRepository.class);
    private final RetailPurchaseReceiptRepository receipts = mock(RetailPurchaseReceiptRepository.class);
    private final RetailSupplierPaymentRepository payments = mock(RetailSupplierPaymentRepository.class);
    private final RetailSupplierReturnRepository returns = mock(RetailSupplierReturnRepository.class);
    private final RetailSupplierReturnItemRepository returnItems = mock(RetailSupplierReturnItemRepository.class);
    private final RetailSupplierLedgerRepository ledger = mock(RetailSupplierLedgerRepository.class);
    private final ProductRepository products = mock(ProductRepository.class);
    private final TenantRepository tenants = mock(TenantRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final InventoryMovementRepository movements = mock(InventoryMovementRepository.class);

    private final RetailProcurementService service = new RetailProcurementService(
            suppliers, orders, receipts, payments, returns, returnItems, ledger, products, tenants, users, movements);

    @AfterEach
    void clearContext() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void retailPackPurchaseReceiptInvoicePaymentReturnAndLedgerUseInventoryUnits() {
        Tenant tenant = retailTenant();
        User user = inventoryManager(tenant);
        Product product = product(tenant);
        RetailSupplier supplier = supplier(tenant);
        List<RetailSupplierLedgerEntry> entries = new ArrayList<>();
        authenticate(tenant, user);
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
        when(suppliers.existsByTenantIdAndGstin(anyLong(), anyString())).thenReturn(false);
        when(suppliers.save(any(RetailSupplier.class))).thenAnswer(invocation -> {
            RetailSupplier saved = invocation.getArgument(0);
            saved.setId(5L);
            return saved;
        });
        when(ledger.save(any(RetailSupplierLedgerEntry.class))).thenAnswer(invocation -> {
            RetailSupplierLedgerEntry entry = invocation.getArgument(0);
            entries.add(entry);
            return entry;
        });
        service.createSupplier(new RetailSupplierRequest(
                "Retail Supplier", null, null, null, null, null, null,
                new BigDecimal("100.00"), "PAYABLE", LocalDate.of(2026, 12, 1)));
        supplier.setActive(true);

        when(suppliers.findByIdAndTenantId(5L, 7L)).thenReturn(Optional.of(supplier));
        when(orders.existsByTenantIdAndPurchaseOrderNumber(eq(7L), anyString())).thenReturn(false);
        when(products.findByIdAndTenantId(1L, 7L)).thenReturn(Optional.of(product));
        AtomicReference<RetailPurchaseOrder> storedOrder = new AtomicReference<>();
        when(orders.save(any(RetailPurchaseOrder.class))).thenAnswer(invocation -> {
            RetailPurchaseOrder order = invocation.getArgument(0);
            if (order.getId() == null) {
                order.getItems().get(0).setId(81L);
                order.setId(71L);
            }
            storedOrder.set(order);
            return order;
        });
        RetailPurchaseOrderRequest orderRequest = new RetailPurchaseOrderRequest(
                5L, "PO-20261211-D9B35359-B756-405F-8A5E", null, List.of(
                new RetailPurchaseOrderRequest.Item(1L, 1, new BigDecimal("48.00"),
                        BigDecimal.ZERO, "strip")));
        Map<String, Object> orderView = service.createPurchaseOrder(orderRequest);
        RetailPurchaseOrder order = storedOrder.get();
        RetailPurchaseOrderItem orderItem = order.getItems().get(0);
        assertTrue(order.getPurchaseOrderNumber().matches("PO\\d{6}-\\d{2}"));
        assertEquals(11, order.getPurchaseOrderNumber().length());
        assertEquals(order.getPurchaseOrderNumber(), orderView.get("purchaseOrderNumber"));
        assertEquals(12, ((Map<?, ?>) ((List<?>) orderView.get("items")).get(0))
                .get("orderedInventoryQuantity"));

        when(orders.findByIdAndTenantIdForUpdate(71L, 7L)).thenReturn(Optional.of(order));
        when(receipts.findByTenantIdAndIdempotencyKey(7L, "retail-grn-1")).thenReturn(Optional.empty());
        when(receipts.save(any(RetailPurchaseReceipt.class))).thenAnswer(invocation -> {
            RetailPurchaseReceipt receipt = invocation.getArgument(0);
            receipt.setId(91L);
            return receipt;
        });
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(products.save(product)).thenReturn(product);
        when(movements.save(any(InventoryMovement.class))).thenAnswer(invocation -> invocation.getArgument(0));
        Map<String, Object> receipt = service.receivePurchase(71L, new RetailPurchaseReceiveRequest(
                "DEL-1", List.of(new RetailPurchaseReceiveRequest.Item(81L, 1))), "retail-grn-1");
        Map<?, ?> receivedLine = (Map<?, ?>) ((List<?>) receipt.get("items")).get(0);
        assertEquals("strip", receivedLine.get("quantityUnit"));
        assertEquals(12, receivedLine.get("inventoryQuantity"));
        assertEquals(12, product.getQuantity());
        assertEquals(12, orderItem.getReceivedInventoryQuantity());

        when(orders.existsByTenantIdAndSupplierIdAndSupplierInvoiceNumber(7L, 5L, "INV-1"))
                .thenReturn(false);
        when(payments.sumPaymentsByOrder(7L, 71L))
                .thenReturn(BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("15.00"));
        when(returnItems.sumCreditsByOrder(71L)).thenReturn(
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("12.00"));
        service.recordSupplierInvoice(71L, new RetailSupplierInvoiceRequest(
                "INV-1", LocalDate.of(2026, 12, 2), null, new BigDecimal("48.00")));

        when(payments.findByTenantIdAndIdempotencyKey(7L, "retail-payment-1")).thenReturn(Optional.empty());
        when(payments.save(any(RetailSupplierPayment.class))).thenAnswer(invocation -> {
            RetailSupplierPayment payment = invocation.getArgument(0);
            payment.setId(101L);
            return payment;
        });
        service.paySupplier(71L, new RetailSupplierPaymentRequest(
                new BigDecimal("15.00"), "CASH", "CASH-1"), "retail-payment-1");

        when(returns.findByTenantIdAndIdempotencyKey(7L, "retail-return-1")).thenReturn(Optional.empty());
        when(returns.existsByTenantIdAndCreditNoteNumber(7L, "CN-1")).thenReturn(false);
        when(returns.save(any(RetailSupplierReturn.class))).thenAnswer(invocation -> {
            RetailSupplierReturn returned = invocation.getArgument(0);
            returned.setId(111L);
            return returned;
        });
        when(products.save(product)).thenReturn(product);
        when(returns.findByTenantIdAndPurchaseOrderIdOrderByCreatedAtDesc(7L, 71L)).thenReturn(List.of());
        when(payments.findByTenantIdAndPurchaseOrderIdOrderByPaidAtDesc(7L, 71L)).thenReturn(List.of());
        Map<String, Object> supplierReturn = service.returnToSupplier(71L,
                new RetailSupplierReturnRequest("CN-1", "Three damaged tablets",
                        List.of(new RetailSupplierReturnRequest.Item(81L, 3))), "retail-return-1");
        Map<?, ?> returnedLine = (Map<?, ?>) ((List<?>) supplierReturn.get("items")).get(0);
        assertEquals("piece", returnedLine.get("quantityUnit"));
        assertEquals(3, returnedLine.get("quantity"));
        assertEquals(new BigDecimal("12.00"), supplierReturn.get("creditAmount"));
        assertEquals(9, product.getQuantity());
        assertEquals(3, orderItem.getReturnedInventoryQuantity());
        assertEquals(List.of(
                new BigDecimal("100.00"), new BigDecimal("48.00"),
                new BigDecimal("-15.00"), new BigDecimal("-12.00")),
                entries.stream().map(RetailSupplierLedgerEntry::getBalanceDelta).toList());
        verify(movements).save(argThat(movement ->
                movement.getMovementType() == InventoryMovement.MovementType.RECEIPT
                        && movement.getDeltaQty() == 12));
        verify(movements).save(argThat(movement ->
                movement.getMovementType() == InventoryMovement.MovementType.RETURN
                        && movement.getDeltaQty() == -3));
    }

    @Test
    void retailProcurementRejectsPharmacyTenant() {
        Tenant tenant = retailTenant();
        tenant.setStoreType(StoreType.PHARMACY);
        authenticate(tenant, inventoryManager(tenant));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));

        assertThrows(ResponseStatusException.class, () -> service.listSuppliers(0, 50));
    }

    @Test
    void purchaseOrderProductSearchReturnsOnlyCurrentRetailersProducts() {
        Tenant tenant = retailTenant();
        User user = inventoryManager(tenant);
        Product product = product(tenant);
        authenticate(tenant, user);
        when(products.findBySearchAndTenantId(eq(7L), eq("clothing"), any()))
                .thenReturn(new PageImpl<>(List.of(product)));

        var result = service.listProducts(" clothing ", 0, 50);

        assertEquals(1, result.getTotalElements());
        assertEquals(1L, ((Map<?, ?>) result.getContent().get(0)).get("id"));
        assertEquals("Clothing item", ((Map<?, ?>) result.getContent().get(0)).get("name"));
        assertEquals("strip", ((Map<?, ?>) result.getContent().get(0)).get("purchaseUnit"));
        verify(products).findBySearchAndTenantId(eq(7L), eq("clothing"), any());
    }

    @Test
    void supplierInvoiceDefaultsToReceivedLinesIncludingTax() {
        Tenant tenant = retailTenant();
        User user = inventoryManager(tenant);
        RetailSupplier supplier = supplier(tenant);
        RetailPurchaseOrder order = new RetailPurchaseOrder();
        order.setId(71L);
        order.setTenant(tenant);
        order.setSupplier(supplier);
        order.setPurchaseOrderNumber("PO202612-33");
        order.setStatus("ORDERED");
        RetailPurchaseOrderItem item = new RetailPurchaseOrderItem();
        item.setProduct(product(tenant));
        item.setOrderedQuantity(5);
        item.setReceivedQuantity(2);
        item.setUnitCost(new BigDecimal("100.00"));
        item.setTaxRate(new BigDecimal("5.00"));
        order.addItem(item);
        authenticate(tenant, user);
        when(orders.findByIdAndTenantIdForUpdate(71L, 7L)).thenReturn(Optional.of(order));
        when(orders.existsByTenantIdAndSupplierIdAndSupplierInvoiceNumber(7L, 5L, "SUP-INV-1"))
                .thenReturn(false);
        when(orders.save(order)).thenReturn(order);
        when(payments.sumPaymentsByOrder(7L, 71L)).thenReturn(BigDecimal.ZERO);
        when(returnItems.sumCreditsByOrder(71L)).thenReturn(BigDecimal.ZERO);
        when(ledger.save(any(RetailSupplierLedgerEntry.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Map<String, Object> result = service.recordSupplierInvoice(71L,
                new RetailSupplierInvoiceRequest(
                        "SUP-INV-1", LocalDate.of(2026, 12, 11), null, null));

        assertEquals(new BigDecimal("210.00"), order.getInvoiceAmount());
        assertEquals(new BigDecimal("210.00"), result.get("calculatedInvoiceAmount"));
        verify(ledger).save(argThat(entry ->
                entry.getEntryType().equals("SUPPLIER_BILL")
                        && entry.getBalanceDelta().compareTo(new BigDecimal("210.00")) == 0));
    }

    @ParameterizedTest
    @ValueSource(strings = {"180.00", "230.00"})
    void supplierInvoiceAllowsAmountBelowOrAboveCalculatedTotal(String enteredAmount) {
        Tenant tenant = retailTenant();
        User user = inventoryManager(tenant);
        RetailSupplier supplier = supplier(tenant);
        RetailPurchaseOrder order = new RetailPurchaseOrder();
        order.setId(71L);
        order.setTenant(tenant);
        order.setSupplier(supplier);
        order.setPurchaseOrderNumber("PO202612-33");
        order.setStatus("ORDERED");
        RetailPurchaseOrderItem item = new RetailPurchaseOrderItem();
        item.setProduct(product(tenant));
        item.setOrderedQuantity(5);
        item.setReceivedQuantity(2);
        item.setUnitCost(new BigDecimal("100.00"));
        item.setTaxRate(new BigDecimal("5.00"));
        order.addItem(item);
        authenticate(tenant, user);
        when(orders.findByIdAndTenantIdForUpdate(71L, 7L)).thenReturn(Optional.of(order));
        when(orders.existsByTenantIdAndSupplierIdAndSupplierInvoiceNumber(
                        7L, 5L, "SUP-INV-" + enteredAmount)).thenReturn(false);
        when(orders.save(order)).thenReturn(order);
        when(payments.sumPaymentsByOrder(7L, 71L)).thenReturn(BigDecimal.ZERO);
        when(returnItems.sumCreditsByOrder(71L)).thenReturn(BigDecimal.ZERO);
        when(ledger.save(any(RetailSupplierLedgerEntry.class)))
                        .thenAnswer(invocation -> invocation.getArgument(0));
        BigDecimal amount = new BigDecimal(enteredAmount);

        Map<String, Object> result = service.recordSupplierInvoice(71L,
                        new RetailSupplierInvoiceRequest(
                                "SUP-INV-" + enteredAmount, LocalDate.of(2026, 12, 11), null, amount));

        assertEquals(amount, order.getInvoiceAmount());
        assertEquals(new BigDecimal("210.00"), result.get("calculatedInvoiceAmount"));
        verify(ledger).save(argThat(entry -> entry.getBalanceDelta().compareTo(amount) == 0));
    }

    @Test
    void supplierLedgerRequiresFinancialOrInventoryManagementRole() {
        Tenant tenant = retailTenant();
        User user = new User();
        user.setEmail("viewer@example.com");
        user.setRole("store_inventory_viewer");
        user.setTenant(tenant);
        authenticate(tenant, user);

        assertThrows(ResponseStatusException.class, () -> service.getSupplierLedger(5L, 0, 50));
    }

    @Test
    void retailReceiptReplayDoesNotAddStockAgainAndRejectsChangedPayload() {
        Tenant tenant = retailTenant();
        User user = inventoryManager(tenant);
        Product product = product(tenant);
        RetailSupplier supplier = supplier(tenant);
        RetailPurchaseOrder order = new RetailPurchaseOrder();
        order.setId(71L);
        order.setTenant(tenant);
        order.setSupplier(supplier);
        order.setPurchaseOrderNumber("PO-IDEMPOTENT");
        order.setStatus("ORDERED");
        RetailPurchaseOrderItem orderItem = new RetailPurchaseOrderItem();
        orderItem.setId(81L);
        orderItem.setProduct(product);
        orderItem.setOrderedQuantity(2);
        orderItem.setReceivedQuantity(0);
        orderItem.setReceivedInventoryQuantity(0);
        orderItem.setReturnedInventoryQuantity(0);
        orderItem.setOrderedUnit("strip");
        orderItem.setInventoryUnit("piece");
        orderItem.setUnitsPerOrderUnit(12);
        orderItem.setUnitCost(new BigDecimal("48.00"));
        orderItem.setTaxRate(BigDecimal.ZERO);
        order.addItem(orderItem);
        authenticate(tenant, user);
        when(orders.findByIdAndTenantIdForUpdate(71L, 7L)).thenReturn(Optional.of(order));
        AtomicReference<RetailPurchaseReceipt> storedReceipt = new AtomicReference<>();
        when(receipts.findByTenantIdAndIdempotencyKey(7L, "replay-key"))
                .thenAnswer(invocation -> Optional.ofNullable(storedReceipt.get()));
        when(receipts.save(any(RetailPurchaseReceipt.class))).thenAnswer(invocation -> {
            RetailPurchaseReceipt saved = invocation.getArgument(0);
            saved.setId(91L);
            storedReceipt.set(saved);
            return saved;
        });
        when(products.findByIdAndTenantIdForUpdate(1L, 7L)).thenReturn(Optional.of(product));
        when(products.save(product)).thenReturn(product);
        when(movements.save(any(InventoryMovement.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(orders.save(order)).thenReturn(order);
        RetailPurchaseReceiveRequest request = new RetailPurchaseReceiveRequest(
                null, List.of(new RetailPurchaseReceiveRequest.Item(81L, 1)));

        Map<String, Object> first = service.receivePurchase(71L, request, "replay-key");
        Map<String, Object> replay = service.receivePurchase(71L, request, "replay-key");
        RetailPurchaseReceiveRequest differentRequest = new RetailPurchaseReceiveRequest(
                null, List.of(new RetailPurchaseReceiveRequest.Item(81L, 2)));

        assertEquals(12, product.getQuantity());
        assertEquals(1, orderItem.getReceivedQuantity());
        assertEquals(false, first.get("idempotentReplay"));
        assertEquals(true, replay.get("idempotentReplay"));
        assertThrows(ResponseStatusException.class,
                () -> service.receivePurchase(71L, differentRequest, "replay-key"));
        verify(movements, times(1)).save(any(InventoryMovement.class));
    }

    private Tenant retailTenant() {
        Tenant tenant = new Tenant();
        tenant.setId(7);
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

    private Product product(Tenant tenant) {
        Product product = new Product();
        product.setId(1L);
        product.setTenant(tenant);
        product.setName("Clothing item");
        product.setSku("SKU-1");
        product.setQuantity(0);
        product.setInventoryUnit("piece");
        product.setPurchaseUnit("strip");
        product.setUnitsPerPurchaseUnit(12);
        return product;
    }

    private RetailSupplier supplier(Tenant tenant) {
        RetailSupplier supplier = new RetailSupplier();
        supplier.setId(5L);
        supplier.setTenant(tenant);
        supplier.setName("Retail Supplier");
        return supplier;
    }

    private void authenticate(Tenant tenant, User user) {
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user.getEmail(), null, List.of()));
        when(tenants.findByIdForInventoryRead(7L)).thenReturn(Optional.of(tenant));
        when(users.findByEmail(user.getEmail())).thenReturn(Optional.of(user));
    }

}
