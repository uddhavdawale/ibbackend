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
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class RetailProcurementService {
    private static final int MAX_PAGE_SIZE = 100;
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter PURCHASE_ORDER_MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyyMM");
    private static final SecureRandom PURCHASE_ORDER_RANDOM = new SecureRandom();
    private static final Set<String> PAYMENT_METHODS =
            Set.of("CASH", "BANK_TRANSFER", "UPI", "CARD", "CHEQUE", "OTHER");

    private final RetailSupplierRepository supplierRepository;
    private final RetailPurchaseOrderRepository orderRepository;
    private final RetailPurchaseReceiptRepository receiptRepository;
    private final RetailSupplierPaymentRepository paymentRepository;
    private final RetailSupplierReturnRepository returnRepository;
    private final RetailSupplierReturnItemRepository returnItemRepository;
    private final RetailSupplierLedgerRepository ledgerRepository;
    private final ProductRepository productRepository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final InventoryMovementRepository movementRepository;

    public RetailProcurementService(RetailSupplierRepository supplierRepository,
                                    RetailPurchaseOrderRepository orderRepository,
                                    RetailPurchaseReceiptRepository receiptRepository,
                                    RetailSupplierPaymentRepository paymentRepository,
                                    RetailSupplierReturnRepository returnRepository,
                                    RetailSupplierReturnItemRepository returnItemRepository,
                                    RetailSupplierLedgerRepository ledgerRepository,
                                    ProductRepository productRepository,
                                    TenantRepository tenantRepository,
                                    UserRepository userRepository,
                                    InventoryMovementRepository movementRepository) {
        this.supplierRepository = supplierRepository;
        this.orderRepository = orderRepository;
        this.receiptRepository = receiptRepository;
        this.paymentRepository = paymentRepository;
        this.returnRepository = returnRepository;
        this.returnItemRepository = returnItemRepository;
        this.ledgerRepository = ledgerRepository;
        this.productRepository = productRepository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.movementRepository = movementRepository;
    }

    @Transactional
    public Map<String, Object> createSupplier(RetailSupplierRequest request) {
        Long tenantId = requireWriterTenant();
        String gstin = trimToNull(request.gstin());
        if (gstin != null && supplierRepository.existsByTenantIdAndGstin(tenantId, gstin)) {
            throw conflict("A supplier with this GSTIN already exists");
        }
        RetailSupplier supplier = new RetailSupplier();
        supplier.setTenant(tenantReference(tenantId));
        applySupplierRequest(supplier, request, true);
        supplier = supplierRepository.save(supplier);

        BigDecimal openingBalance = request.openingBalance() == null ? ZERO : money(request.openingBalance());
        if (openingBalance.signum() > 0) {
            String type = normalizeOpeningBalanceType(request.openingBalanceType());
            BigDecimal delta = "CREDIT".equals(type) ? openingBalance.negate() : openingBalance;
            addLedgerEntry(tenantId, supplier, "OPENING_BALANCE", delta,
                    "Opening supplier balance", "SUPPLIER", supplier.getId(),
                    request.openingBalanceDate() == null ? businessDate() : request.openingBalanceDate(),
                    currentUser());
        } else if (request.openingBalanceType() != null || request.openingBalanceDate() != null) {
            throw badRequest("Opening balance date or type requires a positive opening balance");
        }
        return supplierView(supplier);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listSuppliers(int page, int size) {
        Long tenantId = requireRetailTenant();
        return supplierRepository.findByTenantId(tenantId, pageable(page, size, "name"))
                .map(this::supplierView);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listProducts(String search, int page, int size) {
        Long tenantId = requireRetailTenant();
        String normalizedSearch = search == null ? "" : search.trim();
        Page<Product> products = normalizedSearch.isEmpty()
                ? productRepository.findByTenantId(tenantId, pageable(page, size, "name"))
                : productRepository.findBySearchAndTenantId(
                        tenantId, normalizedSearch, pageable(page, size, "name"));
        return products.map(product -> {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", product.getId());
            view.put("name", product.getName());
            view.put("sku", product.getSku());
            view.put("quantity", product.getQuantity());
            view.put("inventoryUnit", product.getInventoryUnit());
            view.put("purchaseUnit", product.getPurchaseUnit());
            view.put("unitsPerPurchaseUnit", product.getUnitsPerPurchaseUnit());
            return view;
        });
    }

    @Transactional(readOnly = true)
    public String generatePurchaseOrderNumber() {
        return generateAvailablePurchaseOrderNumber(requireRetailTenant());
    }

    @Transactional
    public Map<String, Object> updateSupplier(Long supplierId, RetailSupplierRequest request) {
        Long tenantId = requireWriterTenant();
        if (request.openingBalance() != null || request.openingBalanceType() != null
                || request.openingBalanceDate() != null) {
            throw badRequest("Opening balances cannot be edited after supplier creation");
        }
        RetailSupplier supplier = supplierRepository.findByIdAndTenantId(supplierId, tenantId)
                .orElseThrow(() -> notFound("Supplier not found"));
        String gstin = trimToNull(request.gstin());
        if (gstin != null && supplierRepository.existsByTenantIdAndGstinAndIdNot(tenantId, gstin, supplierId)) {
            throw conflict("A supplier with this GSTIN already exists");
        }
        applySupplierRequest(supplier, request, false);
        return supplierView(supplierRepository.save(supplier));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getSupplierPayables(Long supplierId) {
        Long tenantId = requireFinancialTenant();
        RetailSupplier supplier = getSupplier(supplierId, tenantId);
        BigDecimal balance = ledgerRepository.sumBalanceBySupplier(tenantId, supplierId);
        return Map.of(
                "supplierId", supplier.getId(),
                "supplierName", supplier.getName(),
                "balance", balance,
                "outstandingPayable", balance.max(ZERO),
                "supplierCredit", balance.negate().max(ZERO)
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getSupplierLedger(Long supplierId, int page, int size) {
        Long tenantId = requireFinancialTenant();
        RetailSupplier supplier = getSupplier(supplierId, tenantId);
        Page<RetailSupplierLedgerRepository.RetailSupplierLedgerRow> rows =
                ledgerRepository.findLedger(tenantId, supplierId, ledgerPageable(page, size));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("supplierId", supplier.getId());
        result.put("supplierName", supplier.getName());
        BigDecimal balance = ledgerRepository.sumBalanceBySupplier(tenantId, supplierId);
        result.put("balance", balance);
        result.put("outstandingPayable", balance.max(ZERO));
        result.put("supplierCredit", balance.negate().max(ZERO));
        result.put("entries", rows.getContent().stream().map(row -> Map.of(
                "id", row.getId(),
                "entryType", row.getEntryType(),
                "transactionDate", row.getTransactionDate(),
                "balanceDelta", row.getBalanceDelta(),
                "description", row.getDescription(),
                "sourceType", row.getSourceType(),
                "sourceId", row.getSourceId(),
                "runningBalance", row.getRunningBalance())).toList());
        result.put("page", rows.getNumber());
        result.put("size", rows.getSize());
        result.put("totalItems", rows.getTotalElements());
        result.put("totalPages", rows.getTotalPages());
        return result;
    }

    @Transactional
    public Map<String, Object> createPurchaseOrder(RetailPurchaseOrderRequest request) {
        Long tenantId = requireWriterTenant();
        User user = currentUser();
        String number = trimToNull(request.purchaseOrderNumber());
        if (number == null || !number.matches("PO\\d{6}-\\d{2}")) {
            number = generateAvailablePurchaseOrderNumber(tenantId);
        }
        if (orderRepository.existsByTenantIdAndPurchaseOrderNumber(tenantId, number)) {
            throw conflict("Purchase order number already exists");
        }
        RetailSupplier supplier = supplierRepository.findByIdAndTenantId(request.supplierId(), tenantId)
                .filter(RetailSupplier::isActive)
                .orElseThrow(() -> notFound("Active supplier not found"));

        RetailPurchaseOrder order = new RetailPurchaseOrder();
        order.setTenant(tenantReference(tenantId));
        order.setSupplier(supplier);
        order.setPurchaseOrderNumber(number);
        order.setStatus("ORDERED");
        order.setNotes(trimToNull(request.notes()));
        order.setCreatedBy(user);
        Set<Long> productIds = new HashSet<>();
        for (RetailPurchaseOrderRequest.Item requested : request.items()) {
            if (!productIds.add(requested.productId())) {
                throw badRequest("A product can appear only once in a purchase order");
            }
            Product product = productRepository.findByIdAndTenantId(requested.productId(), tenantId)
                    .orElseThrow(() -> notFound("Product not found: " + requested.productId()));
            String inventoryUnit = normalizeUnit(product.getInventoryUnit());
            String purchaseUnit = normalizeUnit(product.getPurchaseUnit());
            int configuredFactor = product.getUnitsPerPurchaseUnit() == null ? 1 : product.getUnitsPerPurchaseUnit();
            if (configuredFactor < 1 || configuredFactor > 1_000_000) {
                throw badRequest("Product purchase-unit conversion is invalid");
            }
            String orderedUnit = resolveOrderUnit(requested.quantityUnit(), purchaseUnit, inventoryUnit);
            int unitsPerOrderUnit = orderedUnit.equalsIgnoreCase(purchaseUnit) ? configuredFactor : 1;
            try {
                Math.multiplyExact(requested.quantity(), unitsPerOrderUnit);
            } catch (ArithmeticException ex) {
                throw badRequest("Ordered stock quantity exceeds the supported limit");
            }
            RetailPurchaseOrderItem item = new RetailPurchaseOrderItem();
            item.setProduct(product);
            item.setOrderedQuantity(requested.quantity());
            item.setReceivedQuantity(0);
            item.setReceivedInventoryQuantity(0);
            item.setReturnedInventoryQuantity(0);
            item.setOrderedUnit(orderedUnit);
            item.setInventoryUnit(inventoryUnit);
            item.setUnitsPerOrderUnit(unitsPerOrderUnit);
            item.setUnitCost(money(requested.unitCost()));
            item.setTaxRate(requested.taxRate() == null ? BigDecimal.ZERO : requested.taxRate());
            order.addItem(item);
        }
        return orderView(orderRepository.save(order), false);
    }

    private String generateAvailablePurchaseOrderNumber(Long tenantId) {
        String yearMonth = YearMonth.now(BUSINESS_ZONE).format(PURCHASE_ORDER_MONTH_FORMAT);
        int firstSuffix = PURCHASE_ORDER_RANDOM.nextInt(100);
        for (int offset = 0; offset < 100; offset++) {
            int suffix = (firstSuffix + offset) % 100;
            String number = "PO" + yearMonth + "-" + String.format(Locale.ROOT, "%02d", suffix);
            if (!orderRepository.existsByTenantIdAndPurchaseOrderNumber(tenantId, number)) {
                return number;
            }
        }
        throw conflict("Unable to generate an available purchase order number for this month");
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listPurchaseOrders(Long supplierId, int page, int size) {
        Long tenantId = requireRetailTenant();
        if (supplierId != null) {
            getSupplier(supplierId, tenantId);
        }
        Page<RetailPurchaseOrder> orders = supplierId == null
                ? orderRepository.findByTenantId(tenantId, pageable(page, size, "createdAt"))
                : orderRepository.findByTenantIdAndSupplierId(
                        tenantId, supplierId, pageable(page, size, "createdAt"));
        return orders.map(order -> orderView(order, false));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getPurchaseOrder(Long orderId) {
        Long tenantId = requireRetailTenant();
        RetailPurchaseOrder order = orderRepository.findByIdAndTenantId(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        return orderView(order, true);
    }

    @Transactional
    public Map<String, Object> receivePurchase(Long orderId, RetailPurchaseReceiveRequest request,
                                                String idempotencyKey) {
        Long tenantId = requireWriterTenant();
        User user = currentUser();
        String key = normalizeKey(idempotencyKey);
        RetailPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        String hash = hashReceiptRequest(orderId, request);
        RetailPurchaseReceipt existing = receiptRepository.findByTenantIdAndIdempotencyKey(tenantId, key)
                .orElse(null);
        if (existing != null) {
            if (!hash.equals(existing.getRequestHash())) {
                throw conflict("Idempotency-Key was already used for a different goods receipt");
            }
            return receiptView(existing, true);
        }
        if (!Set.of("ORDERED", "PARTIALLY_RECEIVED").contains(order.getStatus())) {
            throw conflict("This purchase order cannot receive more stock");
        }
        Map<Long, Integer> requestedByItem = new HashMap<>();
        try {
            for (RetailPurchaseReceiveRequest.Item item : request.items()) {
                requestedByItem.merge(item.purchaseOrderItemId(), item.quantity(), Math::addExact);
            }
        } catch (ArithmeticException ex) {
            throw badRequest("Received quantity exceeds the ordered quantity");
        }
        Map<Long, RetailPurchaseOrderItem> orderItems = order.getItems().stream()
                .collect(java.util.stream.Collectors.toMap(RetailPurchaseOrderItem::getId, item -> item));
        for (Map.Entry<Long, Integer> entry : requestedByItem.entrySet()) {
            RetailPurchaseOrderItem item = orderItems.get(entry.getKey());
            if (item == null) {
                throw badRequest("Purchase order item does not belong to this order");
            }
            if (entry.getValue() > item.getOrderedQuantity() - item.getReceivedQuantity()) {
                throw badRequest("Received quantity exceeds the ordered quantity");
            }
        }

        RetailPurchaseReceipt receipt = new RetailPurchaseReceipt();
        receipt.setTenant(tenantReference(tenantId));
        receipt.setPurchaseOrder(order);
        receipt.setGrnNumber("RGRN-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT));
        receipt.setSupplierDeliveryReference(trimToNull(request.supplierDeliveryReference()));
        receipt.setIdempotencyKey(key);
        receipt.setRequestHash(hash);
        receipt.setReceivedBy(user);
        receipt = receiptRepository.save(receipt);

        Map<Long, Product> lockedProducts = new HashMap<>();
        for (RetailPurchaseReceiveRequest.Item requested : request.items()) {
            RetailPurchaseOrderItem orderItem = orderItems.get(requested.purchaseOrderItemId());
            Product product = lockedProducts.computeIfAbsent(orderItem.getProduct().getId(), productId ->
                    productRepository.findByIdAndTenantIdForUpdate(productId, tenantId)
                            .orElseThrow(() -> notFound("Product not found")));
            int inventoryQuantity;
            int before;
            int after;
            int afterReceivedInventory;
            try {
                inventoryQuantity = Math.multiplyExact(requested.quantity(), orderItem.getUnitsPerOrderUnit());
                before = product.getQuantity() == null ? 0 : product.getQuantity();
                after = Math.addExact(before, inventoryQuantity);
                afterReceivedInventory = Math.addExact(orderItem.getReceivedInventoryQuantity(), inventoryQuantity);
            } catch (ArithmeticException ex) {
                throw conflict("Stock quantity limit exceeded");
            }
            product.setQuantity(after);
            productRepository.save(product);
            orderItem.setReceivedQuantity(Math.addExact(orderItem.getReceivedQuantity(), requested.quantity()));
            orderItem.setReceivedInventoryQuantity(afterReceivedInventory);

            RetailPurchaseReceiptItem receiptItem = new RetailPurchaseReceiptItem();
            receiptItem.setPurchaseOrderItem(orderItem);
            receiptItem.setQuantity(requested.quantity());
            receiptItem.setInventoryQuantity(inventoryQuantity);
            receipt.addItem(receiptItem);
            recordMovement(product, user, InventoryMovement.MovementType.RECEIPT,
                    inventoryQuantity, before, after, "RETAIL_PURCHASE_RECEIPT",
                    receipt.getGrnNumber(), "Retail supplier purchase order received");
        }
        receipt = receiptRepository.save(receipt);
        updateReceiptStatus(order);
        orderRepository.save(order);
        return receiptView(receipt, false);
    }

    @Transactional
    public Map<String, Object> recordSupplierInvoice(Long orderId, RetailSupplierInvoiceRequest request) {
        Long tenantId = requireWriterTenant();
        RetailPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        if ("CANCELLED".equals(order.getStatus())) {
            throw conflict("Cancelled purchase orders cannot be invoiced");
        }
        if (order.getItems().stream().noneMatch(item -> item.getReceivedQuantity() > 0)) {
            throw conflict("Receive goods before recording the supplier invoice");
        }
        String invoiceNumber = request.invoiceNumber().trim();
        BigDecimal calculatedInvoiceAmount = calculateReceivedInvoiceAmount(order);
        BigDecimal invoiceAmount = request.invoiceAmount() == null
                ? calculatedInvoiceAmount : money(request.invoiceAmount());
        if (order.getSupplierInvoiceNumber() != null) {
            boolean sameInvoice = order.getSupplierInvoiceNumber().equals(invoiceNumber)
                    && Objects.equals(order.getInvoiceDate(), request.invoiceDate())
                    && Objects.equals(order.getDueDate(), request.dueDate())
                    && order.getInvoiceAmount().compareTo(invoiceAmount) == 0;
            if (sameInvoice) {
                return orderView(order, true);
            }
            throw conflict("A different supplier invoice is already recorded for this purchase order");
        }
        if (orderRepository.existsByTenantIdAndSupplierIdAndSupplierInvoiceNumber(
                tenantId, order.getSupplier().getId(), invoiceNumber)) {
            throw conflict("Supplier invoice number already exists for this supplier");
        }
        if (request.dueDate() != null && request.dueDate().isBefore(request.invoiceDate())) {
            throw badRequest("Due date cannot be before the invoice date");
        }
        order.setSupplierInvoiceNumber(invoiceNumber);
        order.setInvoiceDate(request.invoiceDate());
        order.setDueDate(request.dueDate());
        order.setInvoiceAmount(invoiceAmount);
        order = orderRepository.save(order);
        addLedgerEntry(tenantId, order.getSupplier(), "SUPPLIER_BILL", invoiceAmount,
                "Supplier bill " + invoiceNumber, "PURCHASE_ORDER", order.getId(),
                request.invoiceDate(), currentUser());
        return orderView(order, false);
    }

    @Transactional
    public Map<String, Object> paySupplier(Long orderId, RetailSupplierPaymentRequest request,
                                           String idempotencyKey) {
        Long tenantId = requireWriterTenant();
        User user = currentUser();
        String key = normalizeKey(idempotencyKey);
        RetailPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        BigDecimal amount = money(request.amount());
        String method = request.method().trim().toUpperCase(Locale.ROOT);
        if (!PAYMENT_METHODS.contains(method)) {
            throw badRequest("Unsupported supplier payment method");
        }
        String hash = hashValues(List.of(String.valueOf(orderId), amount.toPlainString(), method,
                Objects.toString(trimToNull(request.referenceNumber()), "")));
        RetailSupplierPayment existing = paymentRepository.findByTenantIdAndIdempotencyKey(tenantId, key)
                .orElse(null);
        if (existing != null) {
            if (!hash.equals(existing.getRequestHash())) {
                throw conflict("Idempotency-Key was already used for a different supplier payment");
            }
            return paymentView(existing, true);
        }
        if (order.getInvoiceAmount() == null) {
            throw conflict("Record the supplier invoice before paying it");
        }
        BigDecimal paid = paymentRepository.sumPaymentsByOrder(tenantId, orderId);
        BigDecimal credits = returnItemRepository.sumCreditsByOrder(orderId);
        BigDecimal balance = order.getInvoiceAmount().subtract(paid).subtract(credits);
        if (amount.compareTo(balance.max(ZERO)) > 0) {
            throw badRequest("Payment exceeds the supplier payable balance");
        }
        RetailSupplierPayment payment = new RetailSupplierPayment();
        payment.setTenant(tenantReference(tenantId));
        payment.setPurchaseOrder(order);
        payment.setAmount(amount);
        payment.setMethod(method);
        payment.setReferenceNo(trimToNull(request.referenceNumber()));
        payment.setIdempotencyKey(key);
        payment.setRequestHash(hash);
        payment.setPaidBy(user);
        payment = paymentRepository.save(payment);
        addLedgerEntry(tenantId, order.getSupplier(), "PAYMENT", amount.negate(),
                "Payment for purchase order " + order.getPurchaseOrderNumber(), "PAYMENT",
                payment.getId(), businessDate(), user);
        return paymentView(payment, false);
    }

    @Transactional
    public Map<String, Object> returnToSupplier(Long orderId, RetailSupplierReturnRequest request,
                                                String idempotencyKey) {
        Long tenantId = requireWriterTenant();
        User user = currentUser();
        String key = normalizeKey(idempotencyKey);
        RetailPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        String hash = hashReturnRequest(orderId, request);
        RetailSupplierReturn existing = returnRepository.findByTenantIdAndIdempotencyKey(tenantId, key)
                .orElse(null);
        if (existing != null) {
            if (!hash.equals(existing.getRequestHash())) {
                throw conflict("Idempotency-Key was already used for a different supplier return");
            }
            Map<String, Object> replay = supplierReturnView(existing, true);
            replay.put("payable", payableSummary(order));
            return replay;
        }
        if (order.getInvoiceAmount() == null) {
            throw conflict("Record the supplier invoice before returning goods");
        }
        String creditNote = request.creditNoteNumber().trim();
        if (returnRepository.existsByTenantIdAndCreditNoteNumber(tenantId, creditNote)) {
            throw conflict("Supplier credit note number already exists");
        }
        Map<Long, RetailPurchaseOrderItem> orderItems = order.getItems().stream()
                .collect(java.util.stream.Collectors.toMap(RetailPurchaseOrderItem::getId, item -> item));
        Set<Long> uniqueLines = new HashSet<>();
        BigDecimal newCredit = ZERO;
        for (RetailSupplierReturnRequest.Item requested : request.items()) {
            if (!uniqueLines.add(requested.purchaseOrderItemId())) {
                throw badRequest("A purchase order item can appear only once in a supplier return");
            }
            RetailPurchaseOrderItem item = orderItems.get(requested.purchaseOrderItemId());
            if (item == null) {
                throw badRequest("Purchase order item does not belong to this order");
            }
            if (requested.quantity() > item.getReceivedInventoryQuantity()
                    - item.getReturnedInventoryQuantity()) {
                throw badRequest("Return quantity exceeds the inventory quantity received for this order item");
            }
            newCredit = newCredit.add(creditFor(item, requested.quantity()));
        }
        BigDecimal oldCredits = returnItemRepository.sumCreditsByOrder(orderId);
        if (oldCredits.add(newCredit).compareTo(order.getInvoiceAmount()) > 0) {
            throw badRequest("Supplier return credit exceeds the recorded invoice amount");
        }

        RetailSupplierReturn supplierReturn = new RetailSupplierReturn();
        supplierReturn.setTenant(tenantReference(tenantId));
        supplierReturn.setPurchaseOrder(order);
        supplierReturn.setCreditNoteNumber(creditNote);
        supplierReturn.setReason(request.reason().trim());
        supplierReturn.setIdempotencyKey(key);
        supplierReturn.setRequestHash(hash);
        supplierReturn.setCreatedBy(user);
        supplierReturn = returnRepository.save(supplierReturn);

        Map<Long, Product> lockedProducts = new HashMap<>();
        for (RetailSupplierReturnRequest.Item requested : request.items()) {
            RetailPurchaseOrderItem orderItem = orderItems.get(requested.purchaseOrderItemId());
            Product product = lockedProducts.computeIfAbsent(orderItem.getProduct().getId(), productId ->
                    productRepository.findByIdAndTenantIdForUpdate(productId, tenantId)
                            .orElseThrow(() -> notFound("Product not found")));
            int before = product.getQuantity() == null ? 0 : product.getQuantity();
            if (before < requested.quantity()) {
                throw badRequest("Supplier return quantity exceeds available stock");
            }
            int after = before - requested.quantity();
            product.setQuantity(after);
            productRepository.save(product);
            orderItem.setReturnedInventoryQuantity(
                    Math.addExact(orderItem.getReturnedInventoryQuantity(), requested.quantity()));
            BigDecimal credit = creditFor(orderItem, requested.quantity());
            RetailSupplierReturnItem returnItem = new RetailSupplierReturnItem();
            returnItem.setPurchaseOrderItem(orderItem);
            returnItem.setProduct(product);
            returnItem.setQuantity(requested.quantity());
            returnItem.setCreditAmount(credit);
            supplierReturn.addItem(returnItem);
            recordMovement(product, user, InventoryMovement.MovementType.RETURN,
                    -requested.quantity(), before, after, "RETAIL_SUPPLIER_RETURN",
                    String.valueOf(supplierReturn.getId()), request.reason().trim());
        }
        supplierReturn = returnRepository.save(supplierReturn);
        orderRepository.save(order);
        BigDecimal creditTotal = supplierReturn.getItems().stream()
                .map(RetailSupplierReturnItem::getCreditAmount)
                .reduce(ZERO, BigDecimal::add);
        addLedgerEntry(tenantId, order.getSupplier(), "SUPPLIER_RETURN", creditTotal.negate(),
                "Supplier credit note " + creditNote, "SUPPLIER_RETURN", supplierReturn.getId(),
                businessDate(), user);
        Map<String, Object> result = supplierReturnView(supplierReturn, false);
        result.put("payable", payableSummary(order));
        return result;
    }

    @Transactional
    public Map<String, Object> cancelPurchaseOrder(Long orderId) {
        Long tenantId = requireWriterTenant();
        RetailPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        if (!"ORDERED".equals(order.getStatus())
                || order.getItems().stream().anyMatch(item -> item.getReceivedQuantity() > 0)
                || order.getSupplierInvoiceNumber() != null
                || paymentRepository.sumPaymentsByOrder(tenantId, orderId).signum() > 0) {
            throw conflict("Only an unreceived, uninvoiced purchase order with no payments can be cancelled");
        }
        order.setStatus("CANCELLED");
        return orderView(orderRepository.save(order), true);
    }

    private void applySupplierRequest(RetailSupplier supplier, RetailSupplierRequest request, boolean creating) {
        supplier.setName(request.name().trim());
        supplier.setContactName(trimToNull(request.contactName()));
        supplier.setPhone(trimToNull(request.phone()));
        supplier.setEmail(trimToNull(request.email()));
        supplier.setGstin(trimToNull(request.gstin()));
        supplier.setAddress(trimToNull(request.address()));
        if (request.active() != null) {
            supplier.setActive(request.active());
        } else if (creating) {
            supplier.setActive(true);
        }
    }

    private void updateReceiptStatus(RetailPurchaseOrder order) {
        boolean allReceived = order.getItems().stream()
                .allMatch(item -> item.getReceivedQuantity().equals(item.getOrderedQuantity()));
        order.setStatus(allReceived ? "RECEIVED" : "PARTIALLY_RECEIVED");
    }

    private void addLedgerEntry(Long tenantId, RetailSupplier supplier, String entryType, BigDecimal delta,
                                String description, String sourceType, Long sourceId,
                                LocalDate date, User user) {
        RetailSupplierLedgerEntry entry = new RetailSupplierLedgerEntry();
        entry.setTenant(tenantReference(tenantId));
        entry.setSupplier(supplier);
        entry.setEntryType(entryType);
        entry.setTransactionDate(date);
        entry.setBalanceDelta(money(delta));
        entry.setDescription(description);
        entry.setSourceType(sourceType);
        entry.setSourceId(sourceId);
        entry.setCreatedBy(user);
        ledgerRepository.save(entry);
    }

    private BigDecimal creditFor(RetailPurchaseOrderItem item, int quantity) {
        BigDecimal grossCost = item.getUnitCost().multiply(BigDecimal.valueOf(quantity))
                .divide(BigDecimal.valueOf(item.getUnitsPerOrderUnit()), 8, RoundingMode.HALF_UP);
        return grossCost.multiply(BigDecimal.ONE.add(item.getTaxRate().movePointLeft(2)))
                .setScale(2, RoundingMode.HALF_UP);
    }

    private String resolveOrderUnit(String requestedUnit, String purchaseUnit, String inventoryUnit) {
        if (purchaseUnit == null || inventoryUnit == null) {
            throw badRequest("Product inventory and purchase units are not configured");
        }
        String unit = requestedUnit == null || requestedUnit.isBlank()
                ? purchaseUnit : normalizeUnit(requestedUnit);
        if (unit == null) {
            throw badRequest("Purchase quantity unit must contain 1 to 32 characters");
        }
        if (unit.equalsIgnoreCase(purchaseUnit)) {
            return purchaseUnit;
        }
        if (unit.equalsIgnoreCase(inventoryUnit)) {
            return inventoryUnit;
        }
        throw badRequest("Purchase quantity unit must match the product purchase or inventory unit");
    }

    private String normalizeUnit(String value) {
        if (value == null) {
            return null;
        }
        String result = value.trim();
        return result.isEmpty() || result.length() > 32 ? null : result;
    }

    private void recordMovement(Product product, User user, InventoryMovement.MovementType type,
                                int delta, int before, int after, String referenceType,
                                String referenceId, String note) {
        InventoryMovement movement = new InventoryMovement();
        movement.setProduct(product);
        movement.setTenant(product.getTenant());
        movement.setUser(user);
        movement.setMovementType(type);
        movement.setDeltaQty(delta);
        movement.setBeforeQty(before);
        movement.setAfterQty(after);
        movement.setReferenceType(referenceType);
        movement.setReferenceId(referenceId);
        movement.setNote(note);
        movementRepository.save(movement);
    }

    private Map<String, Object> orderView(RetailPurchaseOrder order, boolean includeHistory) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", order.getId());
        view.put("supplierId", order.getSupplier().getId());
        view.put("supplierName", order.getSupplier().getName());
        view.put("purchaseOrderNumber", order.getPurchaseOrderNumber());
        view.put("status", order.getStatus());
        view.put("supplierInvoiceNumber", order.getSupplierInvoiceNumber());
        view.put("invoiceDate", order.getInvoiceDate());
        view.put("dueDate", order.getDueDate());
        view.put("invoiceAmount", order.getInvoiceAmount());
        view.put("calculatedInvoiceAmount", calculateReceivedInvoiceAmount(order));
        view.put("notes", order.getNotes());
        view.put("createdAt", order.getCreatedAt());
        view.put("items", order.getItems().stream().map(item -> {
            Map<String, Object> itemView = new LinkedHashMap<>();
            itemView.put("id", item.getId());
            itemView.put("productId", item.getProduct().getId());
            itemView.put("productName", item.getProduct().getName());
            itemView.put("sku", item.getProduct().getSku());
            itemView.put("orderedQuantity", item.getOrderedQuantity());
            itemView.put("orderedUnit", item.getOrderedUnit());
            itemView.put("unitsPerOrderUnit", item.getUnitsPerOrderUnit());
            itemView.put("orderedInventoryQuantity",
                    Math.multiplyExact(item.getOrderedQuantity(), item.getUnitsPerOrderUnit()));
            itemView.put("inventoryUnit", item.getInventoryUnit());
            itemView.put("receivedQuantity", item.getReceivedQuantity());
            itemView.put("receivedQuantityUnit", item.getOrderedUnit());
            itemView.put("receivedInventoryQuantity", item.getReceivedInventoryQuantity());
            itemView.put("returnedQuantity", item.getReturnedInventoryQuantity());
            itemView.put("returnedQuantityUnit", item.getInventoryUnit());
            itemView.put("unitCost", item.getUnitCost());
            itemView.put("unitCostUnit", item.getOrderedUnit());
            itemView.put("taxRate", item.getTaxRate());
            return itemView;
        }).toList());
        view.put("payable", payableSummary(order));
        if (includeHistory) {
            Long tenantId = (long) order.getTenant().getId();
            view.put("receipts", receiptRepository.findByTenantIdAndPurchaseOrderIdOrderByReceivedAtDesc(
                    tenantId, order.getId()).stream().map(receipt -> receiptView(receipt, false)).toList());
            view.put("payments", paymentRepository.findByTenantIdAndPurchaseOrderIdOrderByPaidAtDesc(
                    tenantId, order.getId()).stream().map(payment -> paymentView(payment, false)).toList());
            view.put("returns", returnRepository.findByTenantIdAndPurchaseOrderIdOrderByCreatedAtDesc(
                    tenantId, order.getId()).stream().map(returned -> supplierReturnView(returned, false)).toList());
        }
        return view;
    }

    private BigDecimal calculateReceivedInvoiceAmount(RetailPurchaseOrder order) {
        return order.getItems().stream()
                .map(item -> item.getUnitCost()
                        .multiply(BigDecimal.valueOf(item.getReceivedQuantity()))
                        .multiply(BigDecimal.ONE.add(item.getTaxRate().movePointLeft(2)))
                        .setScale(2, RoundingMode.HALF_UP))
                .reduce(ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private Map<String, Object> payableSummary(RetailPurchaseOrder order) {
        Map<String, Object> summary = new LinkedHashMap<>();
        if (order.getInvoiceAmount() == null) {
            summary.put("status", "UNBILLED");
            summary.put("invoiceAmount", null);
            summary.put("paidAmount", ZERO);
            summary.put("creditAmount", ZERO);
            summary.put("outstandingAmount", ZERO);
            summary.put("supplierCredit", ZERO);
            return summary;
        }
        Long tenantId = (long) order.getTenant().getId();
        BigDecimal paid = paymentRepository.sumPaymentsByOrder(tenantId, order.getId());
        BigDecimal credit = returnItemRepository.sumCreditsByOrder(order.getId());
        BigDecimal balance = order.getInvoiceAmount().subtract(paid).subtract(credit);
        String status = balance.signum() < 0 ? "CREDIT_BALANCE"
                : balance.signum() == 0 ? "SETTLED"
                : paid.signum() > 0 || credit.signum() > 0 ? "PARTIALLY_SETTLED" : "UNPAID";
        summary.put("status", status);
        summary.put("invoiceAmount", order.getInvoiceAmount());
        summary.put("paidAmount", paid);
        summary.put("creditAmount", credit);
        summary.put("outstandingAmount", balance.max(ZERO));
        summary.put("supplierCredit", balance.negate().max(ZERO));
        return summary;
    }

    private Map<String, Object> supplierView(RetailSupplier supplier) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", supplier.getId());
        view.put("name", supplier.getName());
        view.put("contactName", supplier.getContactName());
        view.put("phone", supplier.getPhone());
        view.put("email", supplier.getEmail());
        view.put("gstin", supplier.getGstin());
        view.put("address", supplier.getAddress());
        view.put("active", supplier.isActive());
        view.put("createdAt", supplier.getCreatedAt());
        return view;
    }

    private Map<String, Object> receiptView(RetailPurchaseReceipt receipt, boolean replayed) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", receipt.getId());
        view.put("grnNumber", receipt.getGrnNumber());
        view.put("purchaseOrderId", receipt.getPurchaseOrder().getId());
        view.put("purchaseOrderNumber", receipt.getPurchaseOrder().getPurchaseOrderNumber());
        view.put("supplierDeliveryReference", receipt.getSupplierDeliveryReference());
        view.put("receivedAt", receipt.getReceivedAt());
        view.put("idempotentReplay", replayed);
        view.put("items", receipt.getItems().stream().map(item -> Map.of(
                "productId", item.getPurchaseOrderItem().getProduct().getId(),
                "productName", item.getPurchaseOrderItem().getProduct().getName(),
                "quantity", item.getQuantity(),
                "quantityUnit", item.getPurchaseOrderItem().getOrderedUnit(),
                "inventoryQuantity", item.getInventoryQuantity(),
                "inventoryUnit", item.getPurchaseOrderItem().getInventoryUnit())).toList());
        return view;
    }

    private Map<String, Object> paymentView(RetailSupplierPayment payment, boolean replayed) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", payment.getId());
        result.put("purchaseOrderId", payment.getPurchaseOrder().getId());
        result.put("amount", payment.getAmount());
        result.put("method", payment.getMethod());
        result.put("referenceNumber", payment.getReferenceNo());
        result.put("paidAt", payment.getPaidAt());
        result.put("idempotentReplay", replayed);
        return result;
    }

    private Map<String, Object> supplierReturnView(RetailSupplierReturn returned, boolean replayed) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", returned.getId());
        view.put("purchaseOrderId", returned.getPurchaseOrder().getId());
        view.put("creditNoteNumber", returned.getCreditNoteNumber());
        view.put("reason", returned.getReason());
        view.put("idempotentReplay", replayed);
        view.put("createdAt", returned.getCreatedAt());
        view.put("items", returned.getItems().stream().map(item -> Map.of(
                "productId", item.getProduct().getId(),
                "quantity", item.getQuantity(),
                "quantityUnit", item.getPurchaseOrderItem().getInventoryUnit(),
                "creditAmount", item.getCreditAmount())).toList());
        view.put("creditAmount", returned.getItems().stream()
                .map(RetailSupplierReturnItem::getCreditAmount).reduce(ZERO, BigDecimal::add));
        return view;
    }

    private RetailSupplier getSupplier(Long supplierId, Long tenantId) {
        return supplierRepository.findByIdAndTenantId(supplierId, tenantId)
                .orElseThrow(() -> notFound("Supplier not found"));
    }

    private Long requireRetailTenant() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        if (tenant.getStoreType() != StoreType.RETAIL) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Retail procurement is not enabled");
        }
        User user = currentUser();
        if (user.getTenant() == null || tenantId != (long) user.getTenant().getId()
                || user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return tenantId;
    }

    private Long requireWriterTenant() {
        Long tenantId = requireRetailTenant();
        if (!UserRolePolicy.canManagePharmacyInventory(currentUser().getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only store admins, store managers, or inventory managers can manage procurement");
        }
        return tenantId;
    }

    private Long requireFinancialTenant() {
        Long tenantId = requireRetailTenant();
        String role = currentUser().getRole();
        if (!UserRolePolicy.canManageBilling(role) && !UserRolePolicy.canManagePharmacyInventory(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return tenantId;
    }

    private User currentUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return userRepository.findByEmail(authentication.getName())
                .or(() -> userRepository.findByUsername(authentication.getName()))
                .filter(user -> !user.isDisabled() && !UserRolePolicy.isDisabledRole(user.getRole()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
    }

    private Tenant tenantReference(Long tenantId) {
        return tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
    }

    private PageRequest pageable(int page, int size, String sort) {
        int safeSize = size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
        Sort sortBy = sort.equals("createdAt") ? Sort.by(sort).descending().and(Sort.by("id").descending())
                : Sort.by(sort).ascending().and(Sort.by("id").ascending());
        return PageRequest.of(Math.max(page, 0), safeSize, sortBy);
    }

    private PageRequest ledgerPageable(int page, int size) {
        int safeSize = size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
        return PageRequest.of(Math.max(page, 0), safeSize);
    }

    private LocalDate businessDate() {
        return LocalDate.now(BUSINESS_ZONE);
    }

    private String normalizeKey(String key) {
        String normalized = key == null ? "" : key.trim();
        if (normalized.isEmpty() || normalized.length() > 120) {
            throw badRequest("Idempotency-Key header is required and must be at most 120 characters");
        }
        return normalized;
    }

    private String normalizeOpeningBalanceType(String value) {
        String type = value == null || value.isBlank() ? "PAYABLE" : value.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("PAYABLE", "CREDIT").contains(type)) {
            throw badRequest("Opening balance type must be PAYABLE or CREDIT");
        }
        return type;
    }

    private String hashReceiptRequest(Long orderId, RetailPurchaseReceiveRequest request) {
        List<String> values = new ArrayList<>();
        values.add(String.valueOf(orderId));
        values.add(Objects.toString(trimToNull(request.supplierDeliveryReference()), ""));
        List<RetailPurchaseReceiveRequest.Item> items = request.items().stream()
                .sorted(Comparator.comparing(RetailPurchaseReceiveRequest.Item::purchaseOrderItemId)
                        .thenComparing(RetailPurchaseReceiveRequest.Item::quantity))
                .toList();
        values.add(String.valueOf(items.size()));
        for (RetailPurchaseReceiveRequest.Item item : items) {
            values.add(String.valueOf(item.purchaseOrderItemId()));
            values.add(String.valueOf(item.quantity()));
        }
        return hashValues(values);
    }

    private String hashReturnRequest(Long orderId, RetailSupplierReturnRequest request) {
        List<String> values = new ArrayList<>();
        values.add(String.valueOf(orderId));
        values.add(request.creditNoteNumber().trim());
        values.add(request.reason().trim());
        List<RetailSupplierReturnRequest.Item> items = request.items().stream()
                .sorted(Comparator.comparing(RetailSupplierReturnRequest.Item::purchaseOrderItemId)
                        .thenComparing(RetailSupplierReturnRequest.Item::quantity))
                .toList();
        values.add(String.valueOf(items.size()));
        for (RetailSupplierReturnRequest.Item item : items) {
            values.add(String.valueOf(item.purchaseOrderItemId()));
            values.add(String.valueOf(item.quantity()));
        }
        return hashValues(values);
    }

    private String hashValues(List<String> values) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String value : values) {
                byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                digest.update((byte) (bytes.length >>> 24));
                digest.update((byte) (bytes.length >>> 16));
                digest.update((byte) (bytes.length >>> 8));
                digest.update((byte) bytes.length);
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private BigDecimal money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP);
    }

    private String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
