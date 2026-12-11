package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.pharmacy.dto.PharmacyBatchAllocation;
import org.ib.ibbackend.pharmacy.dto.PharmacyBatchVerificationRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyCustomerReturnReleaseRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyExpiredBatchDisposalRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyStocktakeRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyStockReceiptRequest;
import org.ib.ibbackend.pharmacy.entity.PharmacyBatch;
import org.ib.ibbackend.pharmacy.entity.PharmacyBatchMovement;
import org.ib.ibbackend.pharmacy.entity.PharmacyStocktake;
import org.ib.ibbackend.pharmacy.entity.PharmacyStocktakeItem;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.repository.PharmacyBatchMovementRepository;
import org.ib.ibbackend.pharmacy.repository.PharmacyBatchRepository;
import org.ib.ibbackend.pharmacy.repository.PharmacyStocktakeRepository;
import org.ib.ibbackend.repository.InventoryMovementRepository;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.Duration;
import java.time.ZoneId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@Service
public class PharmacyInventoryService {

    private static final int MAX_PAGE_SIZE = 100;

    private final PharmacyBatchRepository batchRepository;
    private final PharmacyBatchMovementRepository batchMovementRepository;
    private final ProductRepository productRepository;
    private final TenantRepository tenantRepository;
    private final InventoryMovementRepository inventoryMovementRepository;
    private final UserRepository userRepository;
    private final PharmacyStocktakeRepository stocktakeRepository;

    public PharmacyInventoryService(PharmacyBatchRepository batchRepository,
                                    PharmacyBatchMovementRepository batchMovementRepository,
                                    ProductRepository productRepository,
                                    TenantRepository tenantRepository,
                                    InventoryMovementRepository inventoryMovementRepository,
                                    UserRepository userRepository,
                                    PharmacyStocktakeRepository stocktakeRepository) {
        this.batchRepository = batchRepository;
        this.batchMovementRepository = batchMovementRepository;
        this.productRepository = productRepository;
        this.tenantRepository = tenantRepository;
        this.inventoryMovementRepository = inventoryMovementRepository;
        this.userRepository = userRepository;
        this.stocktakeRepository = stocktakeRepository;
    }

    @Transactional
    public void initializeLegacyBatches(Long tenantId) {
        Pageable pageable = PageRequest.of(0, 200, Sort.by("id").ascending());
        Page<Product> page;
        do {
            page = productRepository.findByTenantId(tenantId, pageable);
            for (Product product : page.getContent()) {
                int quantity = product.getQuantity() == null ? 0 : product.getQuantity();
                if (quantity <= 0 || !batchRepository.findByTenantIdAndProductIdAndBatchNumber(
                        tenantId, product.getId(), "LEGACY-" + product.getId()).isEmpty()) {
                    continue;
                }
                PharmacyBatch batch = new PharmacyBatch();
                batch.setTenant(product.getTenant());
                batch.setProduct(product);
                batch.setBatchNumber("LEGACY-" + product.getId());
                batch.setExpiryDate(product.getExpiryDate());
                batch.setAvailableQuantity(quantity);
                batch.setSaleable(false);
                batch.setLegacyBatch(true);
                batch = batchRepository.save(batch);
                recordBatchMovement(tenantId, product, batch, null, "OPENING_BALANCE",
                        quantity, 0, quantity, "TENANT_PHARMACY_ENABLE",
                        String.valueOf(product.getId()), "Opening quantity migrated to a legacy batch");
            }
            pageable = page.nextPageable();
        } while (page.hasNext());
    }

    @Transactional
    public void applyStockMovement(Long tenantId, Product product, int delta,
                                   InventoryMovement.MovementType movementType,
                                   String referenceType, String referenceId, String note, User user) {
        long batchTotal = batchRepository.sumQuantityByTenantAndProduct(tenantId, product.getId());
        int beforeProductQuantity = product.getQuantity() == null ? 0 : product.getQuantity();
        if (batchTotal != beforeProductQuantity) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Pharmacy batch stock is inconsistent; reconcile inventory before continuing");
        }

        if (movementType == InventoryMovement.MovementType.SALE) {
            consumeSaleable(tenantId, product, -delta, referenceType, referenceId, note, user);
        } else if (movementType == InventoryMovement.MovementType.SALE_CANCEL) {
            restoreSale(tenantId, product, delta, referenceType, referenceId, note, user);
        } else if (delta > 0) {
            if (movementType != InventoryMovement.MovementType.RETURN) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Medical/pharmacy stock increases must use a batch receipt with expiry details");
            }
            receiveUntracked(tenantId, product, delta, movementType.name(), referenceType,
                    referenceId, note, false, user);
        } else if (delta < 0) {
            consumeAny(tenantId, product, -delta, movementType.name(), referenceType,
                    referenceId, note, user);
        }
    }

    @Transactional
    public PharmacyStockReceiptResult receiveStock(PharmacyStockReceiptRequest request, String idempotencyKey) {
        Long tenantId = requirePharmacyTenant();
        User user = requireInventoryWriter(tenantId);
        tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        String normalizedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (normalizedKey.isEmpty() || normalizedKey.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key header is required and must be at most 120 characters");
        }
        if (request.expiryDate().isBefore(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot receive an expired batch");
        }
        Product product = productRepository.findByIdAndTenantIdForUpdate(request.productId(), tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        String requestHash = hashReceiptRequest(request);
        var existingReceipt = batchMovementRepository.findByTenantIdAndIdempotencyKey(tenantId, normalizedKey);
        if (existingReceipt.isPresent()) {
            if (!requestHash.equals(existingReceipt.get().getRequestHash())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used for a different stock receipt");
            }
            PharmacyBatch existingBatch = batchRepository.findByIdAndTenantIdForUpdate(
                            existingReceipt.get().getBatch().getId(), tenantId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "Previously received batch is no longer available"));
            return new PharmacyStockReceiptResult(existingBatch, true);
        }
        int beforeProduct = product.getQuantity() == null ? 0 : product.getQuantity();
        long batchTotal = batchRepository.sumQuantityByTenantAndProduct(tenantId, product.getId());
        if (batchTotal != beforeProduct) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Pharmacy batch stock is inconsistent; reconcile inventory before receiving stock");
        }
        PharmacyBatch batch = batchRepository.findByTenantIdAndProductIdAndBatchNumber(
                        tenantId, product.getId(), request.batchNumber().trim())
                .orElseGet(PharmacyBatch::new);

        boolean newBatch = batch.getId() == null;
        if (!newBatch && !Objects.equals(batch.getExpiryDate(), request.expiryDate())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Batch number already exists with a different expiry date");
        }
        int beforeBatch = newBatch ? 0 : batch.getAvailableQuantity();
        batch.setTenant(product.getTenant());
        batch.setProduct(product);
        batch.setBatchNumber(request.batchNumber().trim());
        batch.setExpiryDate(request.expiryDate());
        batch.setPurchasePrice(request.purchasePrice());
        batch.setSupplierReference(trimToNull(request.supplierReference()));
        batch.setSaleable(true);
        batch.setLegacyBatch(false);
        try {
            batch.setAvailableQuantity(Math.addExact(beforeBatch, request.quantity()));
            product.setQuantity(Math.addExact(beforeProduct, request.quantity()));
        } catch (ArithmeticException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock quantity limit exceeded");
        }
        batch = batchRepository.save(batch);
        productRepository.save(product);

        recordBatchMovement(tenantId, product, batch, user, "RECEIPT", request.quantity(),
                beforeBatch, batch.getAvailableQuantity(), "PHARMACY_RECEIPT",
                String.valueOf(batch.getId()), "Pharmacy stock received", normalizedKey, requestHash);
        recordInventoryMovement(product, user, InventoryMovement.MovementType.RECEIPT,
                request.quantity(), beforeProduct, product.getQuantity(), "PHARMACY_RECEIPT",
                String.valueOf(batch.getId()), "Pharmacy batch stock received");
        return new PharmacyStockReceiptResult(batch, false);
    }

    public record PharmacyStockReceiptResult(PharmacyBatch batch, boolean replayed) {
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listBatches(Long productId, boolean includeEmpty,
                                                   LocalDate expiryBefore, int page, int size) {
        Long tenantId = requirePharmacyTenant();
        int safeSize = size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(Math.max(page, 0), safeSize,
                Sort.by("expiryDate").ascending().and(Sort.by("receivedAt").ascending()));
        return batchRepository.searchTenantBatches(tenantId, productId, productId != null,
                        includeEmpty, expiryBefore, expiryBefore != null, pageable)
                .map(this::toBatchView);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getAlerts(int expiryWindowDays) {
        Long tenantId = requirePharmacyTenant();
        int safeDays = Math.max(0, Math.min(expiryWindowDays, 365));
        LocalDate today = LocalDate.now();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("lowStockProductCount", productRepository.countPharmacyLowStockItemsByTenantId(tenantId));
        result.put("expiredBatchCount", batchRepository.countExpiredStock(tenantId, today));
        result.put("expiringBatchCount", batchRepository.countExpiringStock(
                tenantId, today, today.plusDays(safeDays)));
        result.put("expiryWindowDays", safeDays);
        return result;
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listReplenishmentRecommendations(int page, int size) {
        Long tenantId = requirePharmacyTenant();
        Pageable pageable = PageRequest.of(Math.max(page, 0), safePageSize(size));
        LocalDate today = LocalDate.now();
        return productRepository.findPharmacyReplenishmentCandidates(tenantId, today, pageable)
                .map(candidate -> {
                    long productQuantity = candidate.getProductQuantity() == null
                            ? 0 : candidate.getProductQuantity();
                    long batchQuantity = candidate.getBatchQuantity() == null
                            ? 0 : candidate.getBatchQuantity();
                    long saleableQuantity = candidate.getSaleableQuantity() == null
                            ? 0 : candidate.getSaleableQuantity();
                    boolean consistent = productQuantity == batchQuantity;
                    int minimumStock = candidate.getMinimumStock();
                    Map<String, Object> recommendation = new LinkedHashMap<>();
                    recommendation.put("productId", candidate.getProductId());
                    recommendation.put("productName", candidate.getProductName());
                    recommendation.put("sku", candidate.getSku());
                    recommendation.put("minimumStock", minimumStock);
                    recommendation.put("productQuantity", productQuantity);
                    recommendation.put("batchQuantity", batchQuantity);
                    recommendation.put("saleableQuantity", saleableQuantity);
                    recommendation.put("inventoryConsistent", consistent);
                    recommendation.put("reviewRequired", !consistent);
                    recommendation.put("suggestedOrderQuantity", consistent
                            ? (int) Math.max(0, minimumStock - saleableQuantity) : 0);
                    recommendation.put("basis", "MINIMUM_STOCK_GAP");
                    return recommendation;
                });
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listReplenishmentForecast(int coverageDays, int page, int size) {
        Long tenantId = requirePharmacyTenant();
        if (coverageDays < 1 || coverageDays > 90) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "coverageDays must be between 1 and 90");
        }
        LocalDate today = LocalDate.now();
        Pageable pageable = PageRequest.of(Math.max(page, 0), safePageSize(size));
        return productRepository.findPharmacyReplenishmentForecastCandidates(
                        tenantId, today, Instant.now().minus(Duration.ofDays(30)), coverageDays, pageable)
                .map(candidate -> {
                    long productQuantity = candidate.getProductQuantity() == null
                            ? 0 : candidate.getProductQuantity();
                    long batchQuantity = candidate.getBatchQuantity() == null
                            ? 0 : candidate.getBatchQuantity();
                    long saleableQuantity = candidate.getSaleableQuantity() == null
                            ? 0 : candidate.getSaleableQuantity();
                    long openOrderQuantity = candidate.getOpenOrderQuantity() == null
                            ? 0 : candidate.getOpenOrderQuantity();
                    long unitsSold = candidate.getUnitsSoldLast30Days() == null
                            ? 0 : candidate.getUnitsSoldLast30Days();
                    long targetStock = candidate.getTargetStock() == null
                            ? candidate.getMinimumStock() : candidate.getTargetStock();
                    boolean consistent = productQuantity == batchQuantity;
                    Map<String, Object> recommendation = new LinkedHashMap<>();
                    recommendation.put("productId", candidate.getProductId());
                    recommendation.put("productName", candidate.getProductName());
                    recommendation.put("sku", candidate.getSku());
                    recommendation.put("minimumStock", candidate.getMinimumStock());
                    recommendation.put("productQuantity", productQuantity);
                    recommendation.put("batchQuantity", batchQuantity);
                    recommendation.put("saleableQuantity", saleableQuantity);
                    recommendation.put("unitsSoldLast30Days", unitsSold);
                    recommendation.put("averageDailySales", unitsSold / 30.0);
                    recommendation.put("openOrderQuantity", openOrderQuantity);
                    recommendation.put("targetStock", targetStock);
                    recommendation.put("inventoryConsistent", consistent);
                    recommendation.put("reviewRequired", !consistent);
                    recommendation.put("suggestedOrderQuantity", consistent
                            ? Math.max(0, targetStock - saleableQuantity - openOrderQuantity) : 0);
                    recommendation.put("basis", "MINIMUM_STOCK_AND_RECENT_SALES");
                    return recommendation;
                });
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listMovements(Long productId, LocalDate from, LocalDate to,
                                                     int page, int size) {
        Long tenantId = requirePharmacyTenant();
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'from' must be on or before 'to'");
        }
        int safeSize = size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
        Instant fromTime = from == null ? null : from.atStartOfDay(ZoneId.systemDefault()).toInstant();
        Instant toTime = to == null ? null : to.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant();
        Pageable pageable = PageRequest.of(Math.max(page, 0), safeSize, Sort.by("createdAt").descending());
        return batchMovementRepository.searchTenantMovements(
                        tenantId, productId, productId != null, fromTime, fromTime != null,
                        toTime, toTime != null, pageable)
                .map(this::toMovementView);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listWriteOffs(Long productId, LocalDate from, LocalDate to,
                                                    int page, int size) {
        Long tenantId = requirePharmacyTenant();
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'from' must be on or before 'to'");
        }
        int safeSize = size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
        Instant fromTime = from == null ? null : from.atStartOfDay(ZoneId.systemDefault()).toInstant();
        Instant toTime = to == null ? null : to.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant();
        Pageable pageable = PageRequest.of(Math.max(page, 0), safeSize, Sort.by("createdAt").descending());
        return batchMovementRepository.searchTenantWriteOffs(
                        tenantId, productId, productId != null, fromTime, fromTime != null,
                        toTime, toTime != null, pageable)
                .map(this::toMovementView);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listExpiredDisposals(Long productId, LocalDate from, LocalDate to,
                                                           int page, int size) {
        Long tenantId = requirePharmacyTenant();
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "'from' must be on or before 'to'");
        }
        int safeSize = safePageSize(size);
        Instant fromTime = from == null ? null : from.atStartOfDay(ZoneId.systemDefault()).toInstant();
        Instant toTime = to == null ? null : to.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant();
        Pageable pageable = PageRequest.of(Math.max(page, 0), safeSize, Sort.by("createdAt").descending());
        return batchMovementRepository.searchTenantExpiredDisposals(
                        tenantId, productId, productId != null, fromTime, fromTime != null,
                        toTime, toTime != null, pageable)
                .map(this::toMovementView);
    }

    @Transactional
    public Map<String, Object> createStocktake(PharmacyStocktakeRequest request, String idempotencyKey) {
        Long tenantId = requirePharmacyTenant();
        User user = requireInventoryWriter(tenantId);
        tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        String normalizedKey = normalizeIdempotencyKey(idempotencyKey);
        String requestHash = hashStocktakeRequest(request);
        var existing = stocktakeRepository.findByTenantIdAndIdempotencyKey(tenantId, normalizedKey);
        if (existing.isPresent()) {
            if (!requestHash.equals(existing.get().getRequestHash())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used for a different stocktake");
            }
            return stocktakeView(existing.get(), true);
        }

        Set<Long> batchIds = new HashSet<>();
        Map<Long, PharmacyBatch> references = new HashMap<>();
        for (PharmacyStocktakeRequest.Item line : request.items()) {
            if (!batchIds.add(line.batchId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "A batch can only appear once in a stocktake");
            }
            PharmacyBatch reference = batchRepository.findByIdAndTenantId(line.batchId(), tenantId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                            "Batch not found: " + line.batchId()));
            references.put(line.batchId(), reference);
        }

        List<Long> productIds = references.values().stream()
                .map(batch -> batch.getProduct().getId()).distinct().sorted().toList();
        Map<Long, Product> products = new LinkedHashMap<>();
        for (Long productId : productIds) {
            Product product = productRepository.findByIdAndTenantIdForUpdate(productId, tenantId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
            products.put(productId, product);
        }

        List<Long> orderedBatchIds = batchIds.stream().sorted().toList();
        Map<Long, PharmacyBatch> lockedBatches = new LinkedHashMap<>();
        for (Long batchId : orderedBatchIds) {
            PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(batchId, tenantId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));
            lockedBatches.put(batchId, batch);
        }

        Map<Long, Long> productDeltas = new HashMap<>();
        for (PharmacyStocktakeRequest.Item line : request.items()) {
            PharmacyBatch batch = lockedBatches.get(line.batchId());
            Product product = products.get(batch.getProduct().getId());
            int current = batch.getAvailableQuantity() == null ? 0 : batch.getAvailableQuantity();
            if (!Objects.equals(line.expectedQuantity(), current)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Batch quantity changed since the count was started: " + batch.getBatchNumber());
            }
            int aggregate = product.getQuantity() == null ? 0 : product.getQuantity();
            if (batchRepository.sumQuantityByTenantAndProduct(tenantId, product.getId()) != aggregate) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Product and batch quantities are inconsistent");
            }
            productDeltas.merge(product.getId(), (long) line.countedQuantity() - current, Long::sum);
        }

        for (Map.Entry<Long, Long> entry : productDeltas.entrySet()) {
            Product product = products.get(entry.getKey());
            int current = product.getQuantity() == null ? 0 : product.getQuantity();
            long after = current + entry.getValue();
            if (after < 0 || after > Integer.MAX_VALUE) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Stocktake quantity is outside supported limits");
            }
        }

        PharmacyStocktake stocktake = new PharmacyStocktake();
        stocktake.setTenant(tenantRepository.getReferenceById(tenantId));
        stocktake.setReason(request.reason().trim());
        stocktake.setIdempotencyKey(normalizedKey);
        stocktake.setRequestHash(requestHash);
        stocktake.setCreatedBy(user);
        stocktake = stocktakeRepository.saveAndFlush(stocktake);

        for (PharmacyStocktakeRequest.Item line : request.items()) {
            PharmacyBatch batch = lockedBatches.get(line.batchId());
            Product product = products.get(batch.getProduct().getId());
            int before = batch.getAvailableQuantity() == null ? 0 : batch.getAvailableQuantity();
            int delta = line.countedQuantity() - before;
            PharmacyStocktakeItem item = new PharmacyStocktakeItem();
            item.setBatch(batch);
            item.setBeforeQuantity(before);
            item.setCountedQuantity(line.countedQuantity());
            item.setDeltaQuantity(delta);
            stocktake.addItem(item);
            batch.setAvailableQuantity(line.countedQuantity());
            batchRepository.save(batch);
            if (delta != 0) {
                recordBatchMovement(tenantId, product, batch, user, "STOCKTAKE_ADJUSTMENT", delta,
                        before, line.countedQuantity(), "PHARMACY_STOCKTAKE",
                        String.valueOf(stocktake.getId()), request.reason().trim());
            }
        }
        for (Map.Entry<Long, Long> entry : productDeltas.entrySet()) {
            long productDelta = entry.getValue();
            if (productDelta == 0) continue;
            int delta = Math.toIntExact(productDelta);
            Product product = products.get(entry.getKey());
            int before = product.getQuantity() == null ? 0 : product.getQuantity();
            product.setQuantity(Math.toIntExact(before + productDelta));
            productRepository.save(product);
            recordInventoryMovement(product, user, InventoryMovement.MovementType.ADJUSTMENT,
                    delta, before, product.getQuantity(), "PHARMACY_STOCKTAKE",
                    String.valueOf(stocktake.getId()), request.reason().trim());
        }
        return stocktakeView(stocktake, false);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listStocktakes(int page, int size) {
        Long tenantId = requirePharmacyTenant();
        Pageable pageable = PageRequest.of(Math.max(page, 0), safePageSize(size),
                Sort.by("createdAt").descending());
        return stocktakeRepository.findByTenantId(tenantId, pageable)
                .map(stocktake -> stocktakeView(stocktake, false));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getStocktake(Long stocktakeId) {
        Long tenantId = requirePharmacyTenant();
        PharmacyStocktake stocktake = stocktakeRepository.findByIdAndTenantId(stocktakeId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Stocktake not found"));
        return stocktakeView(stocktake, false);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listHeldCustomerReturns(int page, int size) {
        Long tenantId = requirePharmacyTenant();
        Pageable pageable = PageRequest.of(Math.max(page, 0), safePageSize(size),
                Sort.by("createdAt").descending());
        return batchMovementRepository.searchHeldCustomerReturnBatches(tenantId, pageable)
                .map(movement -> {
                    Map<String, Object> item = toMovementView(movement);
                    item.put("availableQuantity", movement.getBatch().getAvailableQuantity());
                    item.put("saleable", movement.getBatch().isSaleable());
                    item.put("legacyBatch", movement.getBatch().isLegacyBatch());
                    return item;
                });
    }

    @Transactional
    public Map<String, Object> releaseCustomerReturnBatch(Long sourceBatchId,
                                                           PharmacyCustomerReturnReleaseRequest request,
                                                           String idempotencyKey) {
        Long tenantId = requirePharmacyTenant();
        User user = requireInventoryWriter(tenantId);
        tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        String normalizedKey = normalizeIdempotencyKey(idempotencyKey);
        String requestHash = hashCustomerReturnReleaseRequest(sourceBatchId, request);
        PharmacyBatch reference = batchRepository.findByIdAndTenantId(sourceBatchId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));
        Product product = productRepository.findByIdAndTenantIdForUpdate(
                        reference.getProduct().getId(), tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        PharmacyBatch source = batchRepository.findByIdAndTenantIdForUpdate(sourceBatchId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));

        var existing = batchMovementRepository.findByTenantIdAndIdempotencyKey(tenantId, normalizedKey);
        if (existing.isPresent()) {
            PharmacyBatchMovement release = existing.get();
            if (!"CUSTOMER_RETURN_RELEASE_OUT".equals(release.getMovementType())
                    || !"CUSTOMER_RETURN_RELEASE".equals(release.getReferenceType())
                    || !requestHash.equals(release.getRequestHash())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used for a different stock operation");
            }
            Long targetId;
            try {
                targetId = Long.valueOf(release.getReferenceId());
            } catch (NumberFormatException ex) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Stored return release record is invalid");
            }
            PharmacyBatch target = batchRepository.findByIdAndTenantId(targetId, tenantId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "Stored return release batch no longer exists"));
            return returnReleaseView(source, target, -release.getDeltaQuantity(), true);
        }

        if (!batchMovementRepository.existsCustomerReturnMovementForBatch(tenantId, sourceBatchId)
                || !source.isLegacyBatch() || source.isSaleable()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Only held batches created by a customer return can be inspected and released");
        }
        if (request.expiryDate().isBefore(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Expired stock cannot be released for sale");
        }
        int sourceBefore = source.getAvailableQuantity() == null ? 0 : source.getAvailableQuantity();
        if (request.quantity() > sourceBefore) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Inspected quantity exceeds the held return quantity");
        }
        int productBefore = product.getQuantity() == null ? 0 : product.getQuantity();
        if (batchRepository.sumQuantityByTenantAndProduct(tenantId, product.getId()) != productBefore) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Product and batch quantities are inconsistent");
        }

        String batchNumber = request.batchNumber().trim();
        Optional<PharmacyBatch> targetMatch = batchRepository.findByTenantIdAndProductIdAndBatchNumber(
                tenantId, product.getId(), batchNumber);
        PharmacyBatch target;
        int targetBefore;
        if (targetMatch.isPresent()) {
            if (targetMatch.get().getId().equals(source.getId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "A held return batch cannot be released back into itself");
            }
            target = batchRepository.findByIdAndTenantIdForUpdate(targetMatch.get().getId(), tenantId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));
            if (!target.isSaleable() || target.isLegacyBatch()
                    || !Objects.equals(target.getExpiryDate(), request.expiryDate())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "The verified batch already exists with different expiry or status");
            }
            targetBefore = target.getAvailableQuantity() == null ? 0 : target.getAvailableQuantity();
            if ((long) targetBefore + request.quantity() > Integer.MAX_VALUE) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Batch quantity is outside supported limits");
            }
        } else {
            target = new PharmacyBatch();
            target.setTenant(product.getTenant());
            target.setProduct(product);
            target.setBatchNumber(batchNumber);
            target.setExpiryDate(request.expiryDate());
            target.setPurchasePrice(source.getPurchasePrice());
            target.setSupplierReference("Customer return inspection");
            target.setSaleable(true);
            target.setLegacyBatch(false);
            targetBefore = 0;
        }
        int sourceAfter = sourceBefore - request.quantity();
        source.setAvailableQuantity(sourceAfter);
        target.setAvailableQuantity(targetBefore + request.quantity());
        if (sourceAfter == 0) source.setLegacyBatch(false);
        batchRepository.save(source);
        target = batchRepository.save(target);
        recordBatchMovement(tenantId, product, source, user, "CUSTOMER_RETURN_RELEASE_OUT",
                -request.quantity(), sourceBefore, sourceAfter, "CUSTOMER_RETURN_RELEASE",
                String.valueOf(target.getId()), request.inspectionNote().trim(), normalizedKey, requestHash);
        recordBatchMovement(tenantId, product, target, user, "CUSTOMER_RETURN_RELEASE_IN",
                request.quantity(), targetBefore, target.getAvailableQuantity(), "CUSTOMER_RETURN_RELEASE",
                String.valueOf(sourceBatchId), request.inspectionNote().trim());
        return returnReleaseView(source, target, request.quantity(), false);
    }

    @Transactional(readOnly = true)
    public List<PharmacyBatchAllocation> getInvoiceAllocations(Long tenantId, String referenceType,
                                                                String invoiceNo) {
        if (tenantId == null || invoiceNo == null || referenceType == null) {
            return List.of();
        }
        boolean pharmacyStore = tenantRepository.findById(tenantId)
                .map(Tenant::getStoreType)
                .map(StoreType::usesPharmacyInventory)
                .orElse(false);
        if (!pharmacyStore) {
            return List.of();
        }
        return batchMovementRepository.findSaleAllocations(tenantId, referenceType, invoiceNo).stream()
                .map(movement -> new PharmacyBatchAllocation(
                        movement.getProduct().getId(),
                        movement.getProduct().getName(),
                        movement.getBatch().getId(),
                        movement.getBatch().getBatchNumber(),
                        movement.getBatch().getExpiryDate(),
                        Math.abs(movement.getDeltaQuantity()),
                        movement.getProduct().getInventoryUnit()))
                .toList();
    }

    @Transactional
    public Map<String, Object> writeOffBatch(Long batchId, int quantity, String reason) {
        Long tenantId = requirePharmacyTenant();
        User user = requireInventoryWriter(tenantId);
        tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        if (quantity <= 0 || reason == null || reason.isBlank() || reason.trim().length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A positive quantity and write-off reason are required");
        }

        PharmacyBatch batchReference = batchRepository.findByIdAndTenantId(batchId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));
        Product product = productRepository.findByIdAndTenantIdForUpdate(
                        batchReference.getProduct().getId(), tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(batchId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));
        if (batch.getAvailableQuantity() < quantity) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Write-off quantity exceeds batch stock");
        }
        int beforeBatch = batch.getAvailableQuantity();
        int beforeProduct = product.getQuantity() == null ? 0 : product.getQuantity();
        if (batchRepository.sumQuantityByTenantAndProduct(tenantId, product.getId()) != beforeProduct) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Product and batch quantities are inconsistent");
        }
        if (beforeProduct < quantity) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Product and batch quantities are inconsistent");
        }
        batch.setAvailableQuantity(beforeBatch - quantity);
        product.setQuantity(beforeProduct - quantity);
        batchRepository.save(batch);
        productRepository.save(product);
        recordBatchMovement(tenantId, product, batch, user, "WRITE_OFF", -quantity,
                beforeBatch, batch.getAvailableQuantity(), "PHARMACY_BATCH_WRITE_OFF",
                String.valueOf(batchId), reason.trim());
        recordInventoryMovement(product, user, InventoryMovement.MovementType.WRITE_OFF,
                -quantity, beforeProduct, product.getQuantity(), "PHARMACY_BATCH_WRITE_OFF",
                String.valueOf(batchId), reason.trim());
        return Map.of("batchId", batchId, "productId", product.getId(),
                "writtenOffQuantity", quantity, "remainingBatchQuantity", batch.getAvailableQuantity(),
                "remainingProductQuantity", product.getQuantity());
    }

    @Transactional
    public Map<String, Object> disposeExpiredBatch(Long batchId,
                                                   PharmacyExpiredBatchDisposalRequest request,
                                                   String idempotencyKey) {
        Long tenantId = requirePharmacyTenant();
        User user = requireInventoryWriter(tenantId);
        tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        String normalizedKey = normalizeIdempotencyKey(idempotencyKey);
        String requestHash = hashExpiredDisposalRequest(batchId, request);
        PharmacyBatch reference = batchRepository.findByIdAndTenantId(batchId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));
        Product product = productRepository.findByIdAndTenantIdForUpdate(
                        reference.getProduct().getId(), tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(batchId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));

        var existing = batchMovementRepository.findByTenantIdAndIdempotencyKey(tenantId, normalizedKey);
        if (existing.isPresent()) {
            PharmacyBatchMovement disposal = existing.get();
            if (!"WRITE_OFF".equals(disposal.getMovementType())
                    || !"EXPIRED_BATCH_DISPOSAL".equals(disposal.getReferenceType())
                    || !batchId.equals(disposal.getBatch().getId())
                    || !requestHash.equals(disposal.getRequestHash())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used for a different stock operation");
            }
            return expiredDisposalView(batch, product, request, disposal.getAfterQuantity(), true);
        }

        LocalDate expiryDate = batch.getExpiryDate();
        if (expiryDate == null || !expiryDate.isBefore(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Only batches with an expiry date before today can use expired-stock disposal");
        }
        int batchBefore = batch.getAvailableQuantity() == null ? 0 : batch.getAvailableQuantity();
        if (request.quantity() > batchBefore) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Disposal quantity exceeds the batch quantity");
        }
        int productBefore = product.getQuantity() == null ? 0 : product.getQuantity();
        if (batchRepository.sumQuantityByTenantAndProduct(tenantId, product.getId()) != productBefore) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Product and batch quantities are inconsistent");
        }
        if (request.quantity() > productBefore) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Product and batch quantities are inconsistent");
        }

        int batchAfter = batchBefore - request.quantity();
        int productAfter = productBefore - request.quantity();
        String disposalMethod = request.disposalMethod().trim();
        String reason = request.reason().trim();
        String disposalReference = trimToNull(request.disposalReference());
        String referenceId = disposalReference == null ? String.valueOf(batchId) : disposalReference;
        String note = "Method: " + disposalMethod + "; Reason: " + reason;
        batch.setAvailableQuantity(batchAfter);
        batch.setSaleable(false);
        product.setQuantity(productAfter);
        batchRepository.save(batch);
        productRepository.save(product);
        recordBatchMovement(tenantId, product, batch, user, "WRITE_OFF", -request.quantity(),
                batchBefore, batchAfter, "EXPIRED_BATCH_DISPOSAL", referenceId, note,
                normalizedKey, requestHash);
        recordInventoryMovement(product, user, InventoryMovement.MovementType.WRITE_OFF,
                -request.quantity(), productBefore, productAfter, "EXPIRED_BATCH_DISPOSAL",
                referenceId, note);
        return expiredDisposalView(batch, product, request, batchAfter, false);
    }

    @Transactional
    public Map<String, Object> verifyLegacyBatch(Long batchId,
                                                  PharmacyBatchVerificationRequest request,
                                                  String idempotencyKey) {
        Long tenantId = requirePharmacyTenant();
        User user = requireInventoryWriter(tenantId);
        tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        String normalizedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (normalizedKey.isEmpty() || normalizedKey.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key header is required and must be at most 120 characters");
        }
        PharmacyBatch reference = batchRepository.findByIdAndTenantId(batchId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));
        Product product = productRepository.findByIdAndTenantIdForUpdate(
                        reference.getProduct().getId(), tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(batchId, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));
        String requestHash = hashVerificationRequest(batchId, request);
        var existingVerification = batchMovementRepository.findByTenantIdAndIdempotencyKey(tenantId, normalizedKey);
        if (existingVerification.isPresent()) {
            if (!requestHash.equals(existingVerification.get().getRequestHash())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Idempotency-Key was already used for a different batch verification");
            }
            Long verifiedBatchId;
            try {
                verifiedBatchId = Long.valueOf(existingVerification.get().getReferenceId());
            } catch (NumberFormatException ex) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Previously verified batch is no longer available");
            }
            PharmacyBatch verifiedBatch = batchRepository.findByIdAndTenantIdForUpdate(verifiedBatchId, tenantId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "Previously verified batch is no longer available"));
            return batchVerificationResponse(batch, verifiedBatch, request.quantity(), true);
        }
        if (request.expiryDate().isBefore(LocalDate.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An expired batch cannot be verified for sale");
        }
        String batchNumber = request.batchNumber().trim();

        if (!batch.isLegacyBatch() || !batch.getBatchNumber().startsWith("LEGACY-")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This held batch cannot be verified as opening stock");
        }
        if (request.quantity() > batch.getAvailableQuantity()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Verification quantity exceeds the remaining opening stock");
        }
        PharmacyBatch targetBatch = batchRepository.findByTenantIdAndProductIdAndBatchNumber(
                tenantId, product.getId(), batchNumber).orElse(null);
        if (targetBatch == batch || targetBatch != null && targetBatch.isLegacyBatch()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The requested batch number is already in use");
        }
        if (targetBatch != null && (!targetBatch.isSaleable()
                || !request.expiryDate().equals(targetBatch.getExpiryDate()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The requested batch exists with different expiry or sale status");
        }
        if (batchRepository.sumQuantityByTenantAndProduct(tenantId, product.getId())
                != (product.getQuantity() == null ? 0 : product.getQuantity())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Product and batch quantities are inconsistent");
        }
        int sourceBefore = batch.getAvailableQuantity();
        int targetBefore = targetBatch == null ? 0 : targetBatch.getAvailableQuantity();
        int targetAfter;
        try {
            targetAfter = Math.addExact(targetBefore, request.quantity());
        } catch (ArithmeticException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Batch quantity limit exceeded");
        }

        if (targetBatch == null) {
            targetBatch = new PharmacyBatch();
            targetBatch.setTenant(product.getTenant());
            targetBatch.setProduct(product);
            targetBatch.setBatchNumber(batchNumber);
            targetBatch.setExpiryDate(request.expiryDate());
            targetBatch.setSaleable(true);
            targetBatch.setLegacyBatch(false);
            targetBatch.setAvailableQuantity(targetAfter);
        } else {
            targetBatch.setAvailableQuantity(targetAfter);
        }
        targetBatch = batchRepository.save(targetBatch);
        batch.setAvailableQuantity(sourceBefore - request.quantity());
        if (batch.getAvailableQuantity() == 0) {
            batch.setLegacyBatch(false);
        }
        batchRepository.save(batch);
        recordBatchMovement(tenantId, product, batch, user, "OPENING_STOCK_VERIFIED_OUT",
                -request.quantity(), sourceBefore, batch.getAvailableQuantity(),
                "PHARMACY_BATCH_VERIFICATION", String.valueOf(targetBatch.getId()),
                "Opening quantity assigned to a verified batch", normalizedKey, requestHash);
        recordBatchMovement(tenantId, product, targetBatch, user, "OPENING_STOCK_VERIFIED_IN",
                request.quantity(), targetBefore, targetAfter, "PHARMACY_BATCH_VERIFICATION",
                String.valueOf(targetBatch.getId()), "Opening quantity assigned to a verified batch");
        return batchVerificationResponse(batch, targetBatch, request.quantity(), false);
    }

    @Transactional(readOnly = true)
    public boolean hasBatchHistory(Long tenantId, Long productId) {
        return tenantRepository.findById(tenantId)
                .map(Tenant::getStoreType)
                .filter(StoreType::usesPharmacyInventory)
                .map(ignored -> batchRepository.existsByTenantIdAndProductId(tenantId, productId))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean isPharmacyTenant(Long tenantId) {
        return tenantRepository.findById(tenantId)
                .map(Tenant::getStoreType)
                .filter(StoreType::usesPharmacyInventory)
                .isPresent();
    }

    private void consumeSaleable(Long tenantId, Product product, int quantity, String referenceType,
                                 String referenceId, String note, User user) {
        if (quantity <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sale quantity must be positive");
        }
        List<PharmacyBatch> batches = batchRepository.findSaleableForUpdate(tenantId,
                product.getId(), LocalDate.now());
        int remaining = quantity;
        for (PharmacyBatch batch : batches) {
            if (remaining == 0) break;
            int before = batch.getAvailableQuantity();
            int taken = Math.min(before, remaining);
            batch.setAvailableQuantity(before - taken);
            batchRepository.save(batch);
            recordBatchMovement(tenantId, product, batch, user, "SALE", -taken, before,
                    batch.getAvailableQuantity(), referenceType, referenceId, note);
            remaining -= taken;
        }
        if (remaining > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Insufficient unexpired batch stock for " + product.getName());
        }
    }

    private void restoreSale(Long tenantId, Product product, int quantity, String cancelType,
                             String referenceId, String note, User user) {
        if (quantity <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Restore quantity must be positive");
        }
        String saleType = "INVOICE_CANCEL".equals(cancelType) ? "INVOICE"
                : "NON_GST_INVOICE_CANCEL".equals(cancelType) ? "NON_GST_INVOICE" : null;
        int remaining = quantity;
        if (saleType != null && referenceId != null) {
            Map<Long, Integer> restoredByBatch = new HashMap<>();
            for (PharmacyBatchMovement restoration : batchMovementRepository.findSaleRestorations(
                    tenantId, cancelType, referenceId, product.getId())) {
                restoredByBatch.merge(restoration.getBatch().getId(),
                        restoration.getDeltaQuantity(), Integer::sum);
            }
            for (PharmacyBatchMovement original : batchMovementRepository.findSaleAllocations(
                    tenantId, saleType, referenceId)) {
                if (!Objects.equals(original.getProduct().getId(), product.getId())) continue;
                int alreadyRestored = restoredByBatch.getOrDefault(original.getBatch().getId(), 0);
                int outstanding = Math.max(0, Math.abs(original.getDeltaQuantity()) - alreadyRestored);
                int restore = Math.min(remaining, outstanding);
                if (restore == 0) continue;
                PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(
                                original.getBatch().getId(), tenantId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "Original sale batch is missing"));
                int before = batch.getAvailableQuantity();
                try {
                    batch.setAvailableQuantity(Math.addExact(before, restore));
                } catch (ArithmeticException ex) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Batch quantity limit exceeded");
                }
                batch.setSaleable(true);
                batchRepository.save(batch);
                recordBatchMovement(tenantId, product, batch, user, "SALE_CANCEL", restore,
                        before, batch.getAvailableQuantity(), cancelType, referenceId, note);
                remaining -= restore;
                if (remaining == 0) break;
            }
        }
        if (remaining > 0) {
            receiveUntracked(tenantId, product, remaining, "SALE_CANCEL", cancelType,
                    referenceId, note, false, user);
        }
    }

    private void consumeAny(Long tenantId, Product product, int quantity, String movementType,
                            String referenceType, String referenceId, String note, User user) {
        int remaining = quantity;
        for (PharmacyBatch batch : batchRepository.findStockForUpdate(tenantId, product.getId())) {
            if (remaining == 0) break;
            int before = batch.getAvailableQuantity();
            int taken = Math.min(before, remaining);
            batch.setAvailableQuantity(before - taken);
            batchRepository.save(batch);
            recordBatchMovement(tenantId, product, batch, user, movementType, -taken, before,
                    batch.getAvailableQuantity(), referenceType, referenceId, note);
            remaining -= taken;
        }
        if (remaining > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Pharmacy batch stock is inconsistent");
        }
    }

    private void receiveUntracked(Long tenantId, Product product, int quantity, String movementType,
                                  String referenceType, String referenceId, String note,
                                  boolean saleable, User user) {
        if (quantity <= 0) return;
        PharmacyBatch batch = new PharmacyBatch();
        batch.setTenant(product.getTenant());
        batch.setProduct(product);
        batch.setBatchNumber("ADJ-" + UUID.randomUUID());
        batch.setAvailableQuantity(quantity);
        batch.setSaleable(saleable);
        batch.setLegacyBatch(true);
        batch = batchRepository.save(batch);
        recordBatchMovement(tenantId, product, batch, user, movementType, quantity, 0,
                quantity, referenceType, referenceId, note);
    }

    private void recordBatchMovement(Long tenantId, Product product, PharmacyBatch batch, User user,
                                    String movementType, int delta, int before, int after,
                                    String referenceType, String referenceId, String note) {
        recordBatchMovement(tenantId, product, batch, user, movementType, delta, before, after,
                referenceType, referenceId, note, null, null);
    }

    private void recordBatchMovement(Long tenantId, Product product, PharmacyBatch batch, User user,
                                     String movementType, int delta, int before, int after,
                                     String referenceType, String referenceId, String note,
                                     String idempotencyKey, String requestHash) {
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
        movement.setIdempotencyKey(idempotencyKey);
        movement.setRequestHash(requestHash);
        movement.setNote(note);
        batchMovementRepository.save(movement);
    }

    private String hashReceiptRequest(PharmacyStockReceiptRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateDigest(digest, String.valueOf(request.productId()));
            updateDigest(digest, request.batchNumber().trim());
            updateDigest(digest, request.expiryDate().toString());
            updateDigest(digest, String.valueOf(request.quantity()));
            updateDigest(digest, request.purchasePrice() == null
                    ? "" : request.purchasePrice().stripTrailingZeros().toPlainString());
            updateDigest(digest, trimToNull(request.supplierReference()) == null
                    ? "" : trimToNull(request.supplierReference()));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private String normalizeIdempotencyKey(String idempotencyKey) {
        String normalizedKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (normalizedKey.isEmpty() || normalizedKey.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key header is required and must be at most 120 characters");
        }
        return normalizedKey;
    }

    private String hashStocktakeRequest(PharmacyStocktakeRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateDigest(digest, request.reason().trim());
            request.items().stream()
                    .sorted(Comparator.comparing(PharmacyStocktakeRequest.Item::batchId))
                    .forEach(item -> {
                        updateDigest(digest, String.valueOf(item.batchId()));
                        updateDigest(digest, String.valueOf(item.expectedQuantity()));
                        updateDigest(digest, String.valueOf(item.countedQuantity()));
                    });
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private String hashCustomerReturnReleaseRequest(Long sourceBatchId,
                                                     PharmacyCustomerReturnReleaseRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateDigest(digest, String.valueOf(sourceBatchId));
            updateDigest(digest, request.batchNumber().trim());
            updateDigest(digest, request.expiryDate().toString());
            updateDigest(digest, String.valueOf(request.quantity()));
            updateDigest(digest, request.inspectionNote().trim());
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private String hashExpiredDisposalRequest(Long batchId, PharmacyExpiredBatchDisposalRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateDigest(digest, String.valueOf(batchId));
            updateDigest(digest, String.valueOf(request.quantity()));
            updateDigest(digest, request.disposalMethod().trim());
            updateDigest(digest, request.reason().trim());
            String reference = trimToNull(request.disposalReference());
            updateDigest(digest, reference == null ? "" : reference);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private void updateDigest(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update((byte) (bytes.length >>> 24));
        digest.update((byte) (bytes.length >>> 16));
        digest.update((byte) (bytes.length >>> 8));
        digest.update((byte) bytes.length);
        digest.update(bytes);
    }

    private void recordInventoryMovement(Product product, User user, InventoryMovement.MovementType type,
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
        inventoryMovementRepository.save(movement);
    }

    private Map<String, Object> toBatchView(PharmacyBatch batch) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", batch.getId());
        item.put("productId", batch.getProduct().getId());
        item.put("productName", batch.getProduct().getName());
        item.put("sku", batch.getProduct().getSku());
        item.put("batchNumber", batch.getBatchNumber());
        item.put("expiryDate", batch.getExpiryDate());
        item.put("availableQuantity", batch.getAvailableQuantity());
        item.put("inventoryUnit", batch.getProduct().getInventoryUnit());
        item.put("purchaseUnit", batch.getProduct().getPurchaseUnit());
        item.put("unitsPerPurchaseUnit", batch.getProduct().getUnitsPerPurchaseUnit());
        int unitsPerPurchaseUnit = batch.getProduct().getUnitsPerPurchaseUnit();
        if (unitsPerPurchaseUnit > 1) {
            item.put("fullPurchaseUnitQuantity", batch.getAvailableQuantity() / unitsPerPurchaseUnit);
            item.put("looseInventoryUnitQuantity", batch.getAvailableQuantity() % unitsPerPurchaseUnit);
        }
        item.put("purchasePrice", batch.getPurchasePrice());
        item.put("supplierReference", batch.getSupplierReference());
        item.put("saleable", batch.isSaleable());
        item.put("legacyBatch", batch.isLegacyBatch());
        item.put("receivedAt", batch.getReceivedAt());
        return item;
    }

    private Map<String, Object> batchVerificationResponse(PharmacyBatch sourceBatch,
                                                           PharmacyBatch verifiedBatch,
                                                           int verifiedQuantity,
                                                           boolean replayed) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("sourceBatchId", sourceBatch.getId());
        result.put("sourceRemainingQuantity", sourceBatch.getAvailableQuantity());
        result.put("batchId", verifiedBatch.getId());
        result.put("productId", verifiedBatch.getProduct().getId());
        result.put("batchNumber", verifiedBatch.getBatchNumber());
        result.put("expiryDate", verifiedBatch.getExpiryDate());
        result.put("availableQuantity", verifiedBatch.getAvailableQuantity());
        result.put("inventoryUnit", verifiedBatch.getProduct().getInventoryUnit());
        result.put("verifiedQuantity", verifiedQuantity);
        result.put("idempotentReplay", replayed);
        return result;
    }

    private String hashVerificationRequest(Long sourceBatchId,
                                           PharmacyBatchVerificationRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            updateDigest(digest, String.valueOf(sourceBatchId));
            updateDigest(digest, request.batchNumber().trim());
            updateDigest(digest, request.expiryDate().toString());
            updateDigest(digest, String.valueOf(request.quantity()));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is not available", ex);
        }
    }

    private Map<String, Object> toMovementView(PharmacyBatchMovement movement) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", movement.getId());
        item.put("productId", movement.getProduct().getId());
        item.put("productName", movement.getProduct().getName());
        item.put("batchId", movement.getBatch().getId());
        item.put("batchNumber", movement.getBatch().getBatchNumber());
        item.put("movementType", movement.getMovementType());
        item.put("deltaQuantity", movement.getDeltaQuantity());
        item.put("quantityUnit", movement.getProduct().getInventoryUnit());
        item.put("beforeQuantity", movement.getBeforeQuantity());
        item.put("afterQuantity", movement.getAfterQuantity());
        item.put("referenceType", movement.getReferenceType());
        item.put("referenceId", movement.getReferenceId());
        item.put("note", movement.getNote());
        item.put("createdAt", movement.getCreatedAt());
        return item;
    }

    private Map<String, Object> stocktakeView(PharmacyStocktake stocktake, boolean replayed) {
        List<Map<String, Object>> items = stocktake.getItems().stream().map(line -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("batchId", line.getBatch().getId());
            item.put("productId", line.getBatch().getProduct().getId());
            item.put("productName", line.getBatch().getProduct().getName());
            item.put("batchNumber", line.getBatch().getBatchNumber());
            item.put("quantityUnit", line.getBatch().getProduct().getInventoryUnit());
            item.put("beforeQuantity", line.getBeforeQuantity());
            item.put("countedQuantity", line.getCountedQuantity());
            item.put("deltaQuantity", line.getDeltaQuantity());
            return item;
        }).toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", stocktake.getId());
        result.put("reason", stocktake.getReason());
        result.put("createdAt", stocktake.getCreatedAt());
        result.put("idempotentReplay", replayed);
        result.put("items", items);
        return result;
    }

    private Map<String, Object> returnReleaseView(PharmacyBatch source, PharmacyBatch target,
                                                   int quantity, boolean replayed) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("sourceBatchId", source.getId());
        result.put("sourceRemainingQuantity", source.getAvailableQuantity());
        result.put("releasedBatchId", target.getId());
        result.put("productId", target.getProduct().getId());
        result.put("batchNumber", target.getBatchNumber());
        result.put("expiryDate", target.getExpiryDate());
        result.put("releasedQuantity", quantity);
        result.put("availableQuantity", target.getAvailableQuantity());
        result.put("inventoryUnit", target.getProduct().getInventoryUnit());
        result.put("idempotentReplay", replayed);
        return result;
    }

    private Map<String, Object> expiredDisposalView(PharmacyBatch batch, Product product,
                                                     PharmacyExpiredBatchDisposalRequest request,
                                                     int remainingBatchQuantity, boolean replayed) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("batchId", batch.getId());
        result.put("productId", product.getId());
        result.put("batchNumber", batch.getBatchNumber());
        result.put("expiryDate", batch.getExpiryDate());
        result.put("disposedQuantity", request.quantity());
        result.put("remainingBatchQuantity", remainingBatchQuantity);
        result.put("remainingProductQuantity", product.getQuantity());
        result.put("disposalMethod", request.disposalMethod());
        result.put("disposalReference", trimToNull(request.disposalReference()));
        result.put("idempotentReplay", replayed);
        return result;
    }

    private int safePageSize(int size) {
        return size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
    }

    private Long requirePharmacyTenant() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        StoreType storeType = tenantRepository.findById(tenantId)
                .map(Tenant::getStoreType)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        if (!storeType.usesPharmacyInventory()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pharmacy inventory is not enabled");
        }
        User user = resolveCurrentUser();
        if (user == null || user.getTenant() == null
                || !tenantId.equals((long) user.getTenant().getId())
                || user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return tenantId;
    }

    private User resolveCurrentUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null) return null;
        return userRepository.findByEmail(authentication.getName())
                .or(() -> userRepository.findByUsername(authentication.getName()))
                .orElse(null);
    }

    private User requireInventoryWriter(Long tenantId) {
        User user = resolveCurrentUser();
        if (user == null || user.getTenant() == null
                || !tenantId.equals((long) user.getTenant().getId())
                || user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())
                || !UserRolePolicy.canManagePharmacyInventory(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only store admins, store managers, or inventory managers can change pharmacy stock");
        }
        return user;
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }
}
