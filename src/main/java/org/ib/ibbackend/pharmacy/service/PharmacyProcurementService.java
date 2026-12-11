package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.dto.*;
import org.ib.ibbackend.pharmacy.entity.*;
import org.ib.ibbackend.pharmacy.repository.*;
import org.ib.ibbackend.repository.InventoryMovementRepository;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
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
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

@Service
public class PharmacyProcurementService {
    private static final int MAX_PAGE_SIZE = 100;
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final Set<String> PAYMENT_METHODS =
            Set.of("CASH", "BANK_TRANSFER", "UPI", "CARD", "CHEQUE", "OTHER");

    private final PharmacySupplierRepository supplierRepository;
    private final PharmacyPurchaseOrderRepository orderRepository;
    private final PharmacyPurchaseOrderItemRepository orderItemRepository;
    private final PharmacyPurchaseReceiptRepository receiptRepository;
    private final PharmacyPurchaseReceiptItemRepository receiptItemRepository;
    private final PharmacySupplierPaymentRepository paymentRepository;
    private final PharmacySupplierReturnRepository returnRepository;
    private final PharmacySupplierReturnItemRepository returnItemRepository;
    private final PharmacyBatchRepository batchRepository;
    private final PharmacyBatchMovementRepository batchMovementRepository;
    private final ProductRepository productRepository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final InventoryMovementRepository inventoryMovementRepository;

    public PharmacyProcurementService(PharmacySupplierRepository supplierRepository,
                                      PharmacyPurchaseOrderRepository orderRepository,
                                      PharmacyPurchaseOrderItemRepository orderItemRepository,
                                      PharmacyPurchaseReceiptRepository receiptRepository,
                                      PharmacyPurchaseReceiptItemRepository receiptItemRepository,
                                      PharmacySupplierPaymentRepository paymentRepository,
                                      PharmacySupplierReturnRepository returnRepository,
                                      PharmacySupplierReturnItemRepository returnItemRepository,
                                      PharmacyBatchRepository batchRepository,
                                      PharmacyBatchMovementRepository batchMovementRepository,
                                      ProductRepository productRepository,
                                      TenantRepository tenantRepository,
                                      UserRepository userRepository,
                                      InventoryMovementRepository inventoryMovementRepository) {
        this.supplierRepository = supplierRepository;
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.receiptRepository = receiptRepository;
        this.receiptItemRepository = receiptItemRepository;
        this.paymentRepository = paymentRepository;
        this.returnRepository = returnRepository;
        this.returnItemRepository = returnItemRepository;
        this.batchRepository = batchRepository;
        this.batchMovementRepository = batchMovementRepository;
        this.productRepository = productRepository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.inventoryMovementRepository = inventoryMovementRepository;
    }

    @Transactional
    public Map<String, Object> createSupplier(PharmacySupplierRequest request) {
        Long tenantId = requireWriterTenant();
        String gstin = trimToNull(request.gstin());
        if (gstin != null && supplierRepository.existsByTenantIdAndGstin(tenantId, gstin)) {
            throw conflict("A supplier with this GSTIN already exists");
        }
        PharmacySupplier supplier = new PharmacySupplier();
        supplier.setTenant(tenantReference(tenantId));
        applySupplierRequest(supplier, request, true);
        return supplierView(supplierRepository.save(supplier));
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listSuppliers(int page, int size) {
        Long tenantId = requirePharmacyTenant();
        int safeSize = size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
        return supplierRepository.findByTenantId(tenantId,
                PageRequest.of(Math.max(page, 0), safeSize,
                        Sort.by("name").ascending().and(Sort.by("id").ascending())))
                .map(this::supplierView);
    }

    @Transactional
    public Map<String, Object> updateSupplier(Long supplierId, PharmacySupplierRequest request) {
        Long tenantId = requireWriterTenant();
        PharmacySupplier supplier = supplierRepository.findByIdAndTenantId(supplierId, tenantId)
                .orElseThrow(() -> notFound("Supplier not found"));
        String gstin = trimToNull(request.gstin());
        if (gstin != null && supplierRepository.existsByTenantIdAndGstinAndIdNot(tenantId, gstin, supplierId)) {
            throw conflict("A supplier with this GSTIN already exists");
        }
        applySupplierRequest(supplier, request, false);
        return supplierView(supplierRepository.save(supplier));
    }

    @Transactional
    public Map<String, Object> createPurchaseOrder(PharmacyPurchaseOrderRequest request) {
        Long tenantId = requireWriterTenant();
        User user = currentUser();
        String poNumber = request.purchaseOrderNumber().trim();
        if (orderRepository.existsByTenantIdAndPurchaseOrderNumber(tenantId, poNumber)) {
            throw conflict("Purchase order number already exists");
        }
        PharmacySupplier supplier = supplierRepository.findByIdAndTenantId(request.supplierId(), tenantId)
                .filter(PharmacySupplier::isActive)
                .orElseThrow(() -> notFound("Active supplier not found"));
        Set<Long> productIds = new HashSet<>();
        PharmacyPurchaseOrder order = new PharmacyPurchaseOrder();
        order.setTenant(tenantReference(tenantId));
        order.setSupplier(supplier);
        order.setPurchaseOrderNumber(poNumber);
        order.setStatus("ORDERED");
        order.setNotes(trimToNull(request.notes()));
        order.setCreatedBy(user);
        for (PharmacyPurchaseOrderRequest.Item requestedItem : request.items()) {
            if (!productIds.add(requestedItem.productId())) {
                throw badRequest("A product can appear only once in a purchase order");
            }
            Product product = productRepository.findByIdAndTenantId(requestedItem.productId(), tenantId)
                    .orElseThrow(() -> notFound("Product not found: " + requestedItem.productId()));
            String inventoryUnit = normalizeUnit(product.getInventoryUnit());
            String purchaseUnit = normalizeUnit(product.getPurchaseUnit());
            int unitsPerPurchaseUnit = product.getUnitsPerPurchaseUnit() == null
                    ? 1 : product.getUnitsPerPurchaseUnit();
            String orderedUnit = resolveOrderUnit(requestedItem.quantityUnit(), purchaseUnit, inventoryUnit);
            int unitsPerOrderUnit = orderedUnit.equalsIgnoreCase(purchaseUnit)
                    ? unitsPerPurchaseUnit : 1;
            try {
                Math.multiplyExact(requestedItem.quantity(), unitsPerOrderUnit);
            } catch (ArithmeticException ex) {
                throw badRequest("Ordered stock quantity exceeds the supported limit");
            }
            PharmacyPurchaseOrderItem item = new PharmacyPurchaseOrderItem();
            item.setProduct(product);
            item.setOrderedQuantity(requestedItem.quantity());
            item.setReceivedQuantity(0);
            item.setReturnedQuantity(0);
            item.setOrderedUnit(orderedUnit);
            item.setInventoryUnit(inventoryUnit);
            item.setUnitsPerOrderUnit(unitsPerOrderUnit);
            item.setReceivedInventoryQuantity(0);
            item.setUnitCost(money(requestedItem.unitCost()));
            item.setTaxRate(requestedItem.taxRate() == null ? BigDecimal.ZERO : requestedItem.taxRate());
            order.addItem(item);
        }
        return orderView(orderRepository.save(order), false);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listPurchaseOrders(Long supplierId, int page, int size) {
        Long tenantId = requirePharmacyTenant();
        if (supplierId != null && supplierRepository.findByIdAndTenantId(supplierId, tenantId).isEmpty()) {
            throw notFound("Supplier not found");
        }
        int safeSize = size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
        PageRequest pageable = PageRequest.of(Math.max(page, 0), safeSize,
                Sort.by("createdAt").descending().and(Sort.by("id").descending()));
        Page<PharmacyPurchaseOrder> orders = supplierId == null
                ? orderRepository.findByTenantId(tenantId, pageable)
                : orderRepository.findByTenantIdAndSupplierId(tenantId, supplierId, pageable);
        return orders.map(order -> orderView(order, false));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getSupplierPayables(Long supplierId) {
        Long tenantId = requirePharmacyTenant();
        PharmacySupplier supplier = supplierRepository.findByIdAndTenantId(supplierId, tenantId)
                .orElseThrow(() -> notFound("Supplier not found"));
        BigDecimal invoiced = orderRepository.sumInvoicedBySupplier(tenantId, supplierId);
        BigDecimal paid = paymentRepository.sumPaymentsBySupplier(tenantId, supplierId);
        BigDecimal credits = returnItemRepository.sumCreditsBySupplier(tenantId, supplierId);
        BigDecimal balance = invoiced.subtract(paid).subtract(credits);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("supplierId", supplier.getId());
        result.put("supplierName", supplier.getName());
        result.put("invoiceAmount", invoiced);
        result.put("paidAmount", paid);
        result.put("creditAmount", credits);
        result.put("outstandingAmount", balance.max(ZERO));
        result.put("supplierCredit", balance.negate().max(ZERO));
        return result;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getPurchaseOrder(Long orderId) {
        Long tenantId = requirePharmacyTenant();
        PharmacyPurchaseOrder order = orderRepository.findByIdAndTenantId(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        return orderView(order, true);
    }

    @Transactional
    public Map<String, Object> receivePurchase(Long orderId, PharmacyPurchaseReceiveRequest request,
                                                String idempotencyKey) {
        Long tenantId = requireWriterTenant();
        User user = currentUser();
        String key = normalizeKey(idempotencyKey);
        PharmacyPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        String requestHash = hashReceiptRequest(orderId, request);
        PharmacyPurchaseReceipt existing = receiptRepository.findByTenantIdAndIdempotencyKey(tenantId, key)
                .orElse(null);
        if (existing != null) {
            if (!requestHash.equals(existing.getRequestHash())) {
                throw conflict("Idempotency-Key was already used for a different goods receipt");
            }
            return receiptView(existing, true);
        }
        if (!Set.of("ORDERED", "PARTIALLY_RECEIVED").contains(order.getStatus())) {
            throw conflict("This purchase order cannot receive more stock");
        }
        if (request.items().stream().anyMatch(item -> item.expiryDate().isBefore(LocalDate.now()))) {
            throw badRequest("Cannot receive an expired batch");
        }
        Map<Long, Integer> requestedByOrderItem = new HashMap<>();
        try {
            for (PharmacyPurchaseReceiveRequest.Item requested : request.items()) {
                requestedByOrderItem.merge(requested.purchaseOrderItemId(), requested.quantity(), Math::addExact);
            }
        } catch (ArithmeticException ex) {
            throw badRequest("Received quantity exceeds the ordered quantity");
        }
        Map<Long, PharmacyPurchaseOrderItem> orderItems = new HashMap<>();
        for (PharmacyPurchaseOrderItem item : order.getItems()) {
            orderItems.put(item.getId(), item);
        }
        for (Map.Entry<Long, Integer> entry : requestedByOrderItem.entrySet()) {
            PharmacyPurchaseOrderItem item = orderItems.get(entry.getKey());
            if (item == null) {
                throw badRequest("Purchase order item does not belong to this order");
            }
            if (entry.getValue() > item.getOrderedQuantity() - item.getReceivedQuantity()) {
                throw badRequest("Received quantity exceeds the ordered quantity");
            }
        }

        PharmacyPurchaseReceipt receipt = new PharmacyPurchaseReceipt();
        receipt.setTenant(tenantReference(tenantId));
        receipt.setPurchaseOrder(order);
        receipt.setGrnNumber("GRN-" + UUID.randomUUID().toString().replace("-", "").toUpperCase(Locale.ROOT));
        receipt.setSupplierDeliveryReference(trimToNull(request.supplierDeliveryReference()));
        receipt.setIdempotencyKey(key);
        receipt.setRequestHash(requestHash);
        receipt.setReceivedBy(user);
        receipt = receiptRepository.save(receipt);

        Map<Long, Product> lockedProducts = new HashMap<>();
        for (PharmacyPurchaseReceiveRequest.Item requested : request.items()) {
            PharmacyPurchaseOrderItem orderItem = orderItems.get(requested.purchaseOrderItemId());
            Product product = lockedProducts.computeIfAbsent(orderItem.getProduct().getId(), productId -> {
                Product locked = productRepository.findByIdAndTenantIdForUpdate(productId, tenantId)
                        .orElseThrow(() -> notFound("Product not found"));
                assertBatchBalance(tenantId, locked);
                return locked;
            });
            String batchNumber = requested.batchNumber().trim();
            PharmacyBatch batch = batchRepository.findByTenantIdAndProductIdAndBatchNumber(
                            tenantId, product.getId(), batchNumber)
                    .orElseGet(PharmacyBatch::new);
            boolean newBatch = batch.getId() == null;
            if (!newBatch && (!batch.isSaleable() || batch.isLegacyBatch())) {
                throw conflict("Held legacy or non-saleable stock must be reviewed before receiving into this batch");
            }
            if (!newBatch && !Objects.equals(batch.getExpiryDate(), requested.expiryDate())) {
                throw conflict("Batch number already exists with a different expiry date");
            }
            int beforeBatch = newBatch ? 0 : batch.getAvailableQuantity();
            int beforeProduct = product.getQuantity() == null ? 0 : product.getQuantity();
            int afterBatch;
            int afterProduct;
            int receivedInventoryQuantity;
            int afterReceivedInventoryQuantity;
            try {
                receivedInventoryQuantity = Math.multiplyExact(
                        requested.quantity(), orderItem.getUnitsPerOrderUnit());
                afterBatch = Math.addExact(beforeBatch, receivedInventoryQuantity);
                afterProduct = Math.addExact(beforeProduct, receivedInventoryQuantity);
                afterReceivedInventoryQuantity = Math.addExact(
                        orderItem.getReceivedInventoryQuantity(), receivedInventoryQuantity);
            } catch (ArithmeticException ex) {
                throw conflict("Stock quantity limit exceeded");
            }
            batch.setTenant(product.getTenant());
            batch.setProduct(product);
            batch.setBatchNumber(batchNumber);
            batch.setExpiryDate(requested.expiryDate());
            batch.setSaleable(true);
            batch.setLegacyBatch(false);
            batch.setAvailableQuantity(afterBatch);
            batch.setPurchasePrice(weightedPurchasePrice(batch.getPurchasePrice(), beforeBatch,
                    inventoryUnitCost(orderItem), receivedInventoryQuantity, afterBatch));
            if (newBatch) {
                batch.setSupplierReference(order.getPurchaseOrderNumber());
            }
            batch = batchRepository.save(batch);
            product.setQuantity(afterProduct);
            productRepository.save(product);
            orderItem.setReceivedQuantity(orderItem.getReceivedQuantity() + requested.quantity());
            orderItem.setReceivedInventoryQuantity(afterReceivedInventoryQuantity);
            PharmacyPurchaseReceiptItem receiptItem = new PharmacyPurchaseReceiptItem();
            receiptItem.setPurchaseOrderItem(orderItem);
            receiptItem.setBatch(batch);
            receiptItem.setQuantity(requested.quantity());
            receiptItem.setInventoryQuantity(receivedInventoryQuantity);
            receipt.addItem(receiptItem);
            recordBatchMovement(tenantId, product, batch, user, "RECEIPT", receivedInventoryQuantity,
                    beforeBatch, afterBatch, "PURCHASE_RECEIPT", receipt.getGrnNumber(),
                    "Supplier purchase order " + order.getPurchaseOrderNumber() + " received");
            recordInventoryMovement(product, user, InventoryMovement.MovementType.RECEIPT,
                    receivedInventoryQuantity, beforeProduct, afterProduct, "PURCHASE_RECEIPT",
                    receipt.getGrnNumber(), "Supplier purchase order " + order.getPurchaseOrderNumber() + " received");
        }
        receipt = receiptRepository.save(receipt);
        orderItemRepository.saveAll(order.getItems());
        updateReceiptStatus(order);
        orderRepository.save(order);
        return receiptView(receipt, false);
    }

    @Transactional
    public Map<String, Object> recordSupplierInvoice(Long orderId, PharmacySupplierInvoiceRequest request) {
        Long tenantId = requireWriterTenant();
        PharmacyPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        if ("CANCELLED".equals(order.getStatus())) {
            throw conflict("Cancelled purchase orders cannot be invoiced");
        }
        if (order.getItems().stream().noneMatch(item -> item.getReceivedQuantity() > 0)) {
            throw conflict("Receive goods before recording the supplier invoice");
        }
        String invoiceNumber = request.invoiceNumber().trim();
        BigDecimal invoiceAmount = money(request.invoiceAmount());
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
        orderRepository.save(order);
        return orderView(order, true);
    }

    @Transactional
    public Map<String, Object> paySupplier(Long orderId, PharmacySupplierPaymentRequest request,
                                            String idempotencyKey) {
        Long tenantId = requireWriterTenant();
        User user = currentUser();
        String key = normalizeKey(idempotencyKey);
        PharmacyPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        String method = request.method().trim().toUpperCase(Locale.ROOT);
        if (!PAYMENT_METHODS.contains(method)) {
            throw badRequest("Payment method must be CASH, BANK_TRANSFER, UPI, CARD, CHEQUE, or OTHER");
        }
        BigDecimal amount = money(request.amount());
        String hash = hashValues(List.of(String.valueOf(orderId), amount.toPlainString(), method,
                Objects.toString(trimToNull(request.referenceNumber()), "")));
        PharmacySupplierPayment existing = paymentRepository.findByTenantIdAndIdempotencyKey(tenantId, key)
                .orElse(null);
        if (existing != null) {
            if (!hash.equals(existing.getRequestHash())) {
                throw conflict("Idempotency-Key was already used for a different supplier payment");
            }
            Map<String, Object> replay = paymentView(existing);
            replay.put("idempotentReplay", true);
            return replay;
        }
        if (order.getInvoiceAmount() == null) {
            throw conflict("Record the supplier invoice before paying it");
        }
        BigDecimal alreadyPaid = paymentRepository.sumPaymentsByOrder(tenantId, orderId);
        BigDecimal credits = returnItemRepository.sumCreditsByOrder(tenantId, orderId);
        BigDecimal balance = order.getInvoiceAmount().subtract(alreadyPaid).subtract(credits);
        if (amount.compareTo(balance.max(ZERO)) > 0) {
            throw badRequest("Payment exceeds the supplier payable balance");
        }
        PharmacySupplierPayment payment = new PharmacySupplierPayment();
        payment.setTenant(tenantReference(tenantId));
        payment.setPurchaseOrder(order);
        payment.setAmount(amount);
        payment.setMethod(method);
        payment.setReferenceNo(trimToNull(request.referenceNumber()));
        payment.setIdempotencyKey(key);
        payment.setRequestHash(hash);
        payment.setPaidBy(user);
        Map<String, Object> result = paymentView(paymentRepository.save(payment));
        result.put("idempotentReplay", false);
        return result;
    }

    @Transactional
    public Map<String, Object> returnToSupplier(Long orderId, PharmacySupplierReturnRequest request,
                                                 String idempotencyKey) {
        Long tenantId = requireWriterTenant();
        User user = currentUser();
        String key = normalizeKey(idempotencyKey);
        PharmacyPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
                .orElseThrow(() -> notFound("Purchase order not found"));
        String hash = hashReturnRequest(orderId, request);
        PharmacySupplierReturn existing = returnRepository.findByTenantIdAndIdempotencyKey(tenantId, key)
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
        Set<String> uniqueReturnLines = new HashSet<>();
        Map<Long, PharmacyPurchaseOrderItem> orderItems = new HashMap<>();
        for (PharmacyPurchaseOrderItem item : order.getItems()) {
            orderItems.put(item.getId(), item);
        }
        BigDecimal newCredit = ZERO;
        for (PharmacySupplierReturnRequest.Item requested : request.items()) {
            String uniqueKey = requested.purchaseOrderItemId() + ":" + requested.batchId();
            if (!uniqueReturnLines.add(uniqueKey)) {
                throw badRequest("A purchase order item and batch can appear only once in a return");
            }
            PharmacyPurchaseOrderItem item = orderItems.get(requested.purchaseOrderItemId());
            if (item == null) {
                throw badRequest("Purchase order item does not belong to this order");
            }
            long receivedFromBatch = receiptItemRepository.sumInventoryQuantityByOrderItemAndBatch(
                    item.getId(), requested.batchId());
            long alreadyReturned = returnItemRepository.sumQuantityByOrderItemAndBatch(
                    item.getId(), requested.batchId());
            if (requested.quantity() > receivedFromBatch - alreadyReturned) {
                throw badRequest("Return quantity exceeds the quantity received from this batch");
            }
            BigDecimal credit = creditFor(item, requested.quantity());
            newCredit = newCredit.add(credit);
        }
        BigDecimal oldCredits = returnItemRepository.sumCreditsByOrder(tenantId, orderId);
        if (oldCredits.add(newCredit).compareTo(order.getInvoiceAmount()) > 0) {
            throw badRequest("Supplier return credit exceeds the recorded invoice amount");
        }

        PharmacySupplierReturn supplierReturn = new PharmacySupplierReturn();
        supplierReturn.setTenant(tenantReference(tenantId));
        supplierReturn.setPurchaseOrder(order);
        supplierReturn.setCreditNoteNumber(creditNote);
        supplierReturn.setReason(request.reason().trim());
        supplierReturn.setIdempotencyKey(key);
        supplierReturn.setRequestHash(hash);
        supplierReturn.setCreatedBy(user);
        supplierReturn = returnRepository.save(supplierReturn);

        Map<Long, Product> lockedProducts = new HashMap<>();
        for (PharmacySupplierReturnRequest.Item requested : request.items()) {
            PharmacyPurchaseOrderItem item = orderItems.get(requested.purchaseOrderItemId());
            Product product = lockedProducts.computeIfAbsent(item.getProduct().getId(), productId -> {
                Product locked = productRepository.findByIdAndTenantIdForUpdate(productId, tenantId)
                        .orElseThrow(() -> notFound("Product not found"));
                assertBatchBalance(tenantId, locked);
                return locked;
            });
            PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(requested.batchId(), tenantId)
                    .orElseThrow(() -> notFound("Batch not found"));
            if (!Objects.equals(batch.getProduct().getId(), product.getId())) {
                throw badRequest("Batch does not belong to the purchase order product");
            }
            if (batch.getAvailableQuantity() < requested.quantity()) {
                throw badRequest("Supplier return quantity exceeds available batch stock");
            }
            int beforeBatch = batch.getAvailableQuantity();
            int beforeProduct = product.getQuantity() == null ? 0 : product.getQuantity();
            if (beforeProduct < requested.quantity()) {
                throw conflict("Product and batch quantities are inconsistent");
            }
            int afterBatch = beforeBatch - requested.quantity();
            int afterProduct = beforeProduct - requested.quantity();
            batch.setAvailableQuantity(afterBatch);
            batchRepository.save(batch);
            product.setQuantity(afterProduct);
            productRepository.save(product);
            item.setReturnedQuantity(item.getReturnedQuantity() + requested.quantity());
            BigDecimal credit = creditFor(item, requested.quantity());
            PharmacySupplierReturnItem returnItem = new PharmacySupplierReturnItem();
            returnItem.setPurchaseOrderItem(item);
            returnItem.setBatch(batch);
            returnItem.setQuantity(requested.quantity());
            returnItem.setCreditAmount(credit);
            supplierReturn.addItem(returnItem);
            recordBatchMovement(tenantId, product, batch, user, "SUPPLIER_RETURN",
                    -requested.quantity(), beforeBatch, afterBatch, "PHARMACY_SUPPLIER_RETURN",
                    String.valueOf(supplierReturn.getId()), request.reason().trim());
            recordInventoryMovement(product, user, InventoryMovement.MovementType.RETURN,
                    -requested.quantity(), beforeProduct, afterProduct, "PHARMACY_SUPPLIER_RETURN",
                    String.valueOf(supplierReturn.getId()), request.reason().trim());
        }
        supplierReturn = returnRepository.save(supplierReturn);
        orderItemRepository.saveAll(order.getItems());
        Map<String, Object> result = supplierReturnView(supplierReturn, false);
        result.put("payable", payableSummary(order));
        return result;
    }

    @Transactional
    public Map<String, Object> cancelPurchaseOrder(Long orderId) {
        Long tenantId = requireWriterTenant();
        PharmacyPurchaseOrder order = orderRepository.findByIdAndTenantIdForUpdate(orderId, tenantId)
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

    private void applySupplierRequest(PharmacySupplier supplier, PharmacySupplierRequest request, boolean creating) {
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

    private void updateReceiptStatus(PharmacyPurchaseOrder order) {
        boolean allReceived = order.getItems().stream()
                .allMatch(item -> item.getReceivedQuantity().equals(item.getOrderedQuantity()));
        order.setStatus(allReceived ? "RECEIVED" : "PARTIALLY_RECEIVED");
    }

    private void assertBatchBalance(Long tenantId, Product product) {
        long batchTotal = batchRepository.sumQuantityByTenantAndProduct(tenantId, product.getId());
        int productQuantity = product.getQuantity() == null ? 0 : product.getQuantity();
        if (batchTotal != productQuantity) {
            throw conflict("Pharmacy batch stock is inconsistent; reconcile inventory before continuing");
        }
    }

    private BigDecimal weightedPurchasePrice(BigDecimal existing, int existingQuantity,
                                             BigDecimal newCost, int newQuantity, int resultingQuantity) {
        if (existing == null || existingQuantity <= 0) {
            return money(newCost);
        }
        return existing.multiply(BigDecimal.valueOf(existingQuantity))
                .add(newCost.multiply(BigDecimal.valueOf(newQuantity)))
                .divide(BigDecimal.valueOf(resultingQuantity), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal creditFor(PharmacyPurchaseOrderItem item, int quantity) {
        BigDecimal factor = BigDecimal.ONE.add(item.getTaxRate().movePointLeft(2));
        return item.getUnitCost().multiply(BigDecimal.valueOf(quantity))
                .divide(BigDecimal.valueOf(item.getUnitsPerOrderUnit()), 8, RoundingMode.HALF_UP)
                .multiply(factor)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal inventoryUnitCost(PharmacyPurchaseOrderItem item) {
        return item.getUnitCost().divide(BigDecimal.valueOf(item.getUnitsPerOrderUnit()),
                2, RoundingMode.HALF_UP);
    }

    private String resolveOrderUnit(String requestedUnit, String purchaseUnit, String inventoryUnit) {
        if (purchaseUnit == null || inventoryUnit == null) {
            throw badRequest("Product inventory and purchase units are not configured");
        }
        String normalized = requestedUnit == null || requestedUnit.isBlank()
                ? purchaseUnit : normalizeUnit(requestedUnit);
        if (normalized == null) {
            throw badRequest("Purchase quantity unit must contain 1 to 32 characters");
        }
        if (normalized.equalsIgnoreCase(purchaseUnit)) {
            return purchaseUnit;
        }
        if (normalized.equalsIgnoreCase(inventoryUnit)) {
            return inventoryUnit;
        }
        throw badRequest("Purchase quantity unit must match the product purchase or inventory unit");
    }

    private String normalizeUnit(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() || normalized.length() > 32 ? null : normalized;
    }

    private void recordBatchMovement(Long tenantId, Product product, PharmacyBatch batch, User user,
                                     String movementType, int delta, int before, int after,
                                     String referenceType, String referenceId, String note) {
        PharmacyBatchMovement movement = new PharmacyBatchMovement();
        movement.setTenant(batch.getTenant());
        movement.setProduct(product);
        movement.setBatch(batch);
        movement.setUser(user);
        movement.setMovementType(movementType);
        movement.setDeltaQuantity(delta);
        movement.setBeforeQuantity(before);
        movement.setAfterQuantity(after);
        movement.setReferenceType(referenceType);
        movement.setReferenceId(referenceId);
        movement.setNote(note);
        batchMovementRepository.save(movement);
    }

    private void recordInventoryMovement(Product product, User user, InventoryMovement.MovementType type,
                                         int delta, int before, int after,
                                         String referenceType, String referenceId, String note) {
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
        inventoryMovementRepository.save(movement);
    }

    private Map<String, Object> orderView(PharmacyPurchaseOrder order, boolean includeHistory) {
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
            itemView.put("returnedQuantity", item.getReturnedQuantity());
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
                    tenantId, order.getId()).stream().map(this::paymentView).toList());
            view.put("returns", returnRepository.findByTenantIdAndPurchaseOrderIdOrderByCreatedAtDesc(
                    tenantId, order.getId()).stream().map(returned -> supplierReturnView(returned, false)).toList());
        }
        return view;
    }

    private Map<String, Object> payableSummary(PharmacyPurchaseOrder order) {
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
        BigDecimal credit = returnItemRepository.sumCreditsByOrder(tenantId, order.getId());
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

    private Map<String, Object> supplierView(PharmacySupplier supplier) {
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

    private Map<String, Object> receiptView(PharmacyPurchaseReceipt receipt, boolean replayed) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", receipt.getId());
        view.put("grnNumber", receipt.getGrnNumber());
        view.put("purchaseOrderId", receipt.getPurchaseOrder().getId());
        view.put("purchaseOrderNumber", receipt.getPurchaseOrder().getPurchaseOrderNumber());
        view.put("supplierDeliveryReference", receipt.getSupplierDeliveryReference());
        view.put("receivedAt", receipt.getReceivedAt());
        view.put("idempotentReplay", replayed);
        view.put("items", receipt.getItems().stream().map(item -> {
            Map<String, Object> itemView = new LinkedHashMap<>();
            itemView.put("productId", item.getPurchaseOrderItem().getProduct().getId());
            itemView.put("productName", item.getPurchaseOrderItem().getProduct().getName());
            itemView.put("batchId", item.getBatch().getId());
            itemView.put("batchNumber", item.getBatch().getBatchNumber());
            itemView.put("expiryDate", item.getBatch().getExpiryDate());
            itemView.put("quantity", item.getQuantity());
            itemView.put("quantityUnit", item.getPurchaseOrderItem().getOrderedUnit());
            itemView.put("inventoryQuantity", item.getInventoryQuantity());
            itemView.put("inventoryUnit", item.getPurchaseOrderItem().getInventoryUnit());
            return itemView;
        }).toList());
        return view;
    }

    private Map<String, Object> paymentView(PharmacySupplierPayment payment) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", payment.getId());
        view.put("purchaseOrderId", payment.getPurchaseOrder().getId());
        view.put("amount", payment.getAmount());
        view.put("method", payment.getMethod());
        view.put("referenceNumber", payment.getReferenceNo());
        view.put("paidAt", payment.getPaidAt());
        return view;
    }

    private Map<String, Object> supplierReturnView(PharmacySupplierReturn supplierReturn, boolean replayed) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", supplierReturn.getId());
        view.put("purchaseOrderId", supplierReturn.getPurchaseOrder().getId());
        view.put("creditNoteNumber", supplierReturn.getCreditNoteNumber());
        view.put("reason", supplierReturn.getReason());
        view.put("idempotentReplay", replayed);
        view.put("createdAt", supplierReturn.getCreatedAt());
        view.put("items", supplierReturn.getItems().stream().map(item -> Map.of(
                "productId", item.getPurchaseOrderItem().getProduct().getId(),
                "batchId", item.getBatch().getId(),
                "batchNumber", item.getBatch().getBatchNumber(),
                "quantity", item.getQuantity(),
                "quantityUnit", item.getPurchaseOrderItem().getInventoryUnit(),
                "creditAmount", item.getCreditAmount())).toList());
        view.put("creditAmount", supplierReturn.getItems().stream()
                .map(PharmacySupplierReturnItem::getCreditAmount)
                .reduce(ZERO, BigDecimal::add));
        return view;
    }

    private Long requirePharmacyTenant() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        if (!tenant.getStoreType().usesPharmacyInventory()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pharmacy procurement is not enabled");
        }
        User user = currentUser();
        if (user == null || user.getTenant() == null || tenantId != (long) user.getTenant().getId()
                || user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return tenantId;
    }

    private Long requireWriterTenant() {
        Long tenantId = requirePharmacyTenant();
        if (!UserRolePolicy.canManagePharmacyInventory(currentUser().getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only store admins, store managers, or inventory managers can manage procurement");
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
                .orElse(null);
    }

    private Tenant tenantReference(Long tenantId) {
        return tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
    }

    private String normalizeKey(String key) {
        String normalized = key == null ? "" : key.trim();
        if (normalized.isEmpty() || normalized.length() > 120) {
            throw badRequest("Idempotency-Key header is required and must be at most 120 characters");
        }
        return normalized;
    }

    private String hashReceiptRequest(Long orderId, PharmacyPurchaseReceiveRequest request) {
        List<String> values = new ArrayList<>();
        values.add(String.valueOf(orderId));
        values.add(Objects.toString(trimToNull(request.supplierDeliveryReference()), ""));
        List<PharmacyPurchaseReceiveRequest.Item> items = request.items().stream()
                .sorted(Comparator.comparing(PharmacyPurchaseReceiveRequest.Item::purchaseOrderItemId)
                        .thenComparing(item -> item.batchNumber().trim())
                        .thenComparing(PharmacyPurchaseReceiveRequest.Item::expiryDate)
                        .thenComparing(PharmacyPurchaseReceiveRequest.Item::quantity))
                .toList();
        values.add(String.valueOf(items.size()));
        for (PharmacyPurchaseReceiveRequest.Item item : items) {
            values.add(String.valueOf(item.purchaseOrderItemId()));
            values.add(item.batchNumber().trim());
            values.add(item.expiryDate().toString());
            values.add(String.valueOf(item.quantity()));
        }
        return hashValues(values);
    }

    private String hashReturnRequest(Long orderId, PharmacySupplierReturnRequest request) {
        List<String> values = new ArrayList<>();
        values.add(String.valueOf(orderId));
        values.add(request.creditNoteNumber().trim());
        values.add(request.reason().trim());
        List<PharmacySupplierReturnRequest.Item> items = request.items().stream()
                .sorted(Comparator.comparing(PharmacySupplierReturnRequest.Item::purchaseOrderItemId)
                        .thenComparing(PharmacySupplierReturnRequest.Item::batchId)
                        .thenComparing(PharmacySupplierReturnRequest.Item::quantity))
                .toList();
        values.add(String.valueOf(items.size()));
        for (PharmacySupplierReturnRequest.Item item : items) {
            values.add(String.valueOf(item.purchaseOrderItemId()));
            values.add(String.valueOf(item.batchId()));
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
                digest.update(value.getBytes(StandardCharsets.UTF_8));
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
