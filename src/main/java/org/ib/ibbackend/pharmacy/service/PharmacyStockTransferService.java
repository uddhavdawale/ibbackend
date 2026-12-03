package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.InventoryMovement;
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
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@Service
public class PharmacyStockTransferService {
    private static final int MAX_PAGE_SIZE = 100;

    private final PharmacyStockTransferRepository transferRepository;
    private final PharmacyBatchRepository batchRepository;
    private final PharmacyBatchMovementRepository batchMovementRepository;
    private final ProductRepository productRepository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;
    private final InventoryMovementRepository inventoryMovementRepository;

    public PharmacyStockTransferService(PharmacyStockTransferRepository transferRepository,
                                        PharmacyBatchRepository batchRepository,
                                        PharmacyBatchMovementRepository batchMovementRepository,
                                        ProductRepository productRepository,
                                        TenantRepository tenantRepository,
                                        UserRepository userRepository,
                                        InventoryMovementRepository inventoryMovementRepository) {
        this.transferRepository = transferRepository;
        this.batchRepository = batchRepository;
        this.batchMovementRepository = batchMovementRepository;
        this.productRepository = productRepository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
        this.inventoryMovementRepository = inventoryMovementRepository;
    }

    private boolean sameProductIdentity(Product source, Product destination) {
        return source.getName() != null && source.getName().equalsIgnoreCase(destination.getName())
                && normalizedSetSize(source.getSetSize()).equals(normalizedSetSize(destination.getSetSize()));
    }

    private String normalizedSetSize(String value) {
        return value == null || value.isBlank() ? "1" : value.trim();
    }

    @Transactional
    public Map<String, Object> createTransfer(PharmacyStockTransferCreateRequest request,
                                              String idempotencyKey) {
        RequestContext context = requireContext();
        if (!context.writeAllowed()) throw denied();
        String key = normalizeKey(idempotencyKey);
        String hash = requestHash(request);
        var existing = transferRepository.findBySourceTenantIdAndIdempotencyKey(
                context.tenantId(), key);
        if (existing.isPresent()) {
            PharmacyStockTransfer previous = existing.get();
            if (!previous.getRequestHash().equals(hash)) {
                throw conflict("Idempotency-Key was already used with a different transfer request");
            }
            return transferView(previous, true, true);
        }
        Tenant destination = tenantRepository.findByIdForInventoryRead(request.destinationTenantId())
                .orElseThrow(() -> notFound("Destination store not found"));
        ensureSameOrganization(context.tenant(), destination);
        if (context.tenantId().equals((long) destination.getId())) {
            throw badRequest("Source and destination stores must be different");
        }

        LinkedHashSet<Long> distinctBatchIds = new LinkedHashSet<>();
        for (PharmacyStockTransferCreateRequest.Item item : request.items()) {
            if (!distinctBatchIds.add(item.batchId())) {
                throw badRequest("A source batch may appear only once in a transfer");
            }
        }

        PharmacyStockTransfer transfer = new PharmacyStockTransfer();
        transfer.setSourceTenant(context.tenant());
        transfer.setDestinationTenant(destination);
        transfer.setCreatedBy(context.user());
        transfer.setIdempotencyKey(key);
        transfer.setRequestHash(hash);

        for (PharmacyStockTransferCreateRequest.Item requested : request.items()) {
            PharmacyBatch batch = batchRepository.findByIdAndTenantId(
                            requested.batchId(), context.tenantId())
                    .orElseThrow(() -> notFound("Source batch not found"));
            if (batch.getAvailableQuantity() == null || batch.getAvailableQuantity() < requested.quantity()
                    || !batch.isSaleable()
                    || (batch.getExpiryDate() != null && batch.getExpiryDate().isBefore(LocalDate.now()))) {
                throw conflict("Transfer quantity must be available, saleable, and not expired");
            }
            Product destinationProduct = productRepository.findBySkuAndTenantId(
                            batch.getProduct().getSku(), (long) destination.getId())
                    .orElseThrow(() -> conflict("A matching product SKU is not configured in the destination store"));
            if (!sameProductIdentity(batch.getProduct(), destinationProduct)) {
                throw conflict("The destination SKU refers to a different product or pack size");
            }
            PharmacyStockTransferItem item = new PharmacyStockTransferItem();
            item.setSourceBatch(batch);
            item.setSourceTenantId(context.tenant().getId());
            item.setDestinationTenantId(destination.getId());
            item.setProductSku(batch.getProduct().getSku());
            item.setProductName(batch.getProduct().getName());
            item.setProductSetSize(normalizedSetSize(batch.getProduct().getSetSize()));
            item.setBatchNumber(batch.getBatchNumber());
            item.setExpiryDate(batch.getExpiryDate());
            item.setQuantity(requested.quantity());
            transfer.addItem(item);
        }
        return transferView(transferRepository.saveAndFlush(transfer), false, true);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listTransfers(int page, int size) {
        RequestContext context = requireContext();
        Pageable pageable = PageRequest.of(Math.max(0, page), safePageSize(size),
                Sort.by("createdAt").descending());
        Page<PharmacyStockTransfer> transfers =
                transferRepository.findByParticipatingTenant(context.tenantId(), pageable);
        List<Map<String, Object>> content = transfers.getContent().stream()
                .map(transfer -> transferView(transfer, false, false)).toList();
        return new PageImpl<>(content, pageable, transfers.getTotalElements());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getTransfer(Long transferId) {
        Long tenantId = requireContext().tenantId();
        PharmacyStockTransfer transfer = transferRepository.findByIdAndParticipatingTenant(transferId, tenantId)
                .orElseThrow(() -> notFound("Transfer not found"));
        return transferView(transfer, false, true);
    }

    @Transactional
    public Map<String, Object> dispatchTransfer(Long transferId) {
        RequestContext context = requireContext();
        if (!context.writeAllowed()) throw denied();
        PharmacyStockTransfer transfer = transferRepository
                .findByIdAndParticipatingTenantForUpdate(transferId, context.tenantId())
                .orElseThrow(() -> notFound("Transfer not found"));
        if (!context.tenantId().equals((long) transfer.getSourceTenant().getId())) {
            throw denied();
        }
        if (transfer.getStatus() == PharmacyStockTransfer.Status.IN_TRANSIT) {
            return transferView(transfer, true, true);
        }
        if (transfer.getStatus() != PharmacyStockTransfer.Status.REQUESTED) {
            throw conflict("Only requested transfers can be dispatched");
        }
        List<PharmacyStockTransferItem> items = transfer.getItems().stream()
                .sorted(Comparator.comparing((PharmacyStockTransferItem item) ->
                                item.getSourceBatch().getProduct().getId())
                        .thenComparing(item -> item.getSourceBatch().getId()))
                .toList();
        for (PharmacyStockTransferItem item : items) {
            Product product = productRepository.findByIdAndTenantIdForUpdate(
                            item.getSourceBatch().getProduct().getId(), context.tenantId())
                    .orElseThrow(() -> notFound("Source product not found"));
            PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(
                            item.getSourceBatch().getId(), context.tenantId())
                    .orElseThrow(() -> notFound("Source batch not found"));
            ensureInventoryConsistent(product, context.tenantId());
            int current = batch.getAvailableQuantity() == null ? 0 : batch.getAvailableQuantity();
            if (current < item.getQuantity() || !batch.isSaleable()
                    || (batch.getExpiryDate() != null && batch.getExpiryDate().isBefore(LocalDate.now()))) {
                throw conflict("Source batch is no longer available for transfer");
            }
            int beforeProduct = product.getQuantity() == null ? 0 : product.getQuantity();
            int afterProduct = checkedSubtract(beforeProduct, item.getQuantity());
            batch.setAvailableQuantity(current - item.getQuantity());
            product.setQuantity(afterProduct);
            batchRepository.save(batch);
            productRepository.save(product);
            recordBatchMovement(batch, context.user(), "TRANSFER_OUT", -item.getQuantity(),
                    current, batch.getAvailableQuantity(), transfer, "Stock dispatched to another store");
            recordInventoryMovement(product, context.user(), InventoryMovement.MovementType.ADJUSTMENT,
                    -item.getQuantity(), beforeProduct, afterProduct, transfer);
        }
        transfer.setStatus(PharmacyStockTransfer.Status.IN_TRANSIT);
        transfer.setDispatchedBy(context.user());
        transfer.setDispatchedAt(Instant.now());
        return transferView(transferRepository.saveAndFlush(transfer), false, true);
    }

    @Transactional
    public Map<String, Object> receiveTransfer(Long transferId,
                                              PharmacyStockTransferReceiveRequest request) {
        RequestContext context = requireContext();
        if (!context.writeAllowed()) throw denied();
        PharmacyStockTransfer transfer = transferRepository
                .findByIdAndParticipatingTenantForUpdate(transferId, context.tenantId())
                .orElseThrow(() -> notFound("Transfer not found"));
        if (!context.tenantId().equals((long) transfer.getDestinationTenant().getId())) {
            throw denied();
        }
        if (transfer.getStatus() == PharmacyStockTransfer.Status.RECEIVED) {
            return transferView(transfer, true, true);
        }
        if (transfer.getStatus() != PharmacyStockTransfer.Status.IN_TRANSIT) {
            throw conflict("Only in-transit transfers can be received");
        }
        Map<Long, PharmacyStockTransferReceiveRequest.Item> receivedByItem = new LinkedHashMap<>();
        for (PharmacyStockTransferReceiveRequest.Item received : request.items()) {
            if (receivedByItem.putIfAbsent(received.transferItemId(), received) != null) {
                throw badRequest("A transfer item may appear only once in a receipt");
            }
        }
        if (receivedByItem.size() != transfer.getItems().size()
                || transfer.getItems().stream().anyMatch(item -> !receivedByItem.containsKey(item.getId()))) {
            throw badRequest("Receipt must include every transfer item exactly once");
        }
        List<PharmacyStockTransferItem> items = transfer.getItems().stream()
                .sorted(Comparator.comparing(PharmacyStockTransferItem::getProductSku)
                        .thenComparing(PharmacyStockTransferItem::getBatchNumber))
                .toList();
        for (PharmacyStockTransferItem item : items) {
            PharmacyStockTransferReceiveRequest.Item received = receivedByItem.get(item.getId());
            if (received.receivedQuantity() > item.getQuantity()) {
                throw badRequest("Received quantity cannot exceed the dispatched quantity");
            }
            boolean discrepancy = received.receivedQuantity() < item.getQuantity();
            if (discrepancy && (received.discrepancyReason() == null
                    || received.discrepancyReason().isBlank())) {
                throw badRequest("A reason is required when the received quantity differs");
            }
            if (!discrepancy && received.discrepancyReason() != null
                    && !received.discrepancyReason().isBlank()) {
                throw badRequest("A discrepancy reason is only allowed when quantities differ");
            }
            item.setReceivedQuantity(received.receivedQuantity());
            item.setDiscrepancyReason(discrepancy ? received.discrepancyReason().trim() : null);
            if (received.receivedQuantity() == 0) {
                continue;
            }
            Product product = productRepository.findBySkuAndTenantIdForUpdate(
                            item.getProductSku(), context.tenantId())
                    .orElseThrow(() -> conflict("A matching product SKU is not configured in the destination store"));
            if (!item.getProductName().equals(product.getName())
                    || !item.getProductSetSize().equals(normalizedSetSize(product.getSetSize()))) {
                throw conflict("Destination product identity changed after the transfer was requested");
            }
            ensureInventoryConsistent(product, context.tenantId());
            PharmacyBatch batch = batchRepository.findByTenantProductAndBatchNumberForUpdate(
                            context.tenantId(), product.getId(), item.getBatchNumber())
                    .orElseGet(() -> newDestinationBatch(product, context.tenant(), item));
            if (batch.getId() != null && !java.util.Objects.equals(batch.getExpiryDate(), item.getExpiryDate())) {
                throw conflict("Destination batch number exists with a different expiry date");
            }
            if (!batch.isSaleable()) {
                throw conflict("Matching destination batch is held and cannot receive saleable stock");
            }
            int beforeBatch = batch.getAvailableQuantity() == null ? 0 : batch.getAvailableQuantity();
            int beforeProduct = product.getQuantity() == null ? 0 : product.getQuantity();
            int afterBatch = checkedAdd(beforeBatch, received.receivedQuantity());
            int afterProduct = checkedAdd(beforeProduct, received.receivedQuantity());
            batch.setAvailableQuantity(afterBatch);
            product.setQuantity(afterProduct);
            batchRepository.save(batch);
            productRepository.save(product);
            item.setDestinationBatch(batch);
            recordBatchMovement(batch, context.user(), "TRANSFER_IN", received.receivedQuantity(),
                    beforeBatch, afterBatch, transfer, "Stock received from another store");
            recordInventoryMovement(product, context.user(), InventoryMovement.MovementType.RECEIPT,
                    received.receivedQuantity(), beforeProduct, afterProduct, transfer);
        }
        transfer.setStatus(PharmacyStockTransfer.Status.RECEIVED);
        transfer.setReceivedBy(context.user());
        transfer.setReceivedAt(Instant.now());
        return transferView(transferRepository.saveAndFlush(transfer), false, true);
    }

    @Transactional
    public Map<String, Object> cancelTransfer(Long transferId) {
        RequestContext context = requireContext();
        if (!context.writeAllowed()) throw denied();
        PharmacyStockTransfer transfer = transferRepository
                .findByIdAndParticipatingTenantForUpdate(transferId, context.tenantId())
                .orElseThrow(() -> notFound("Transfer not found"));
        if (!context.tenantId().equals((long) transfer.getSourceTenant().getId())) {
            throw denied();
        }
        if (transfer.getStatus() == PharmacyStockTransfer.Status.CANCELLED) {
            return transferView(transfer, true, true);
        }
        if (transfer.getStatus() != PharmacyStockTransfer.Status.REQUESTED) {
            throw conflict("Only requested transfers can be cancelled");
        }
        transfer.setStatus(PharmacyStockTransfer.Status.CANCELLED);
        return transferView(transferRepository.saveAndFlush(transfer), false, true);
    }

    private PharmacyBatch newDestinationBatch(Product product, Tenant tenant,
                                              PharmacyStockTransferItem item) {
        PharmacyBatch batch = new PharmacyBatch();
        batch.setTenant(tenant);
        batch.setProduct(product);
        batch.setBatchNumber(item.getBatchNumber());
        batch.setExpiryDate(item.getExpiryDate());
        batch.setAvailableQuantity(0);
        batch.setSaleable(true);
        batch.setLegacyBatch(false);
        return batch;
    }

    private void ensureSameOrganization(Tenant source, Tenant destination) {
        if (source.getOrganization() == null || destination.getOrganization() == null
                || !source.getOrganization().getId().equals(destination.getOrganization().getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Transfers are allowed only between stores in the same organization");
        }
        if (!source.getStoreType().usesPharmacyInventory()
                || !destination.getStoreType().usesPharmacyInventory()) {
            throw badRequest("Both source and destination stores must use pharmacy inventory");
        }
    }

    private void ensureInventoryConsistent(Product product, Long tenantId) {
        long batchTotal = batchRepository.sumQuantityByTenantAndProduct(tenantId, product.getId());
        long productQuantity = product.getQuantity() == null ? 0 : product.getQuantity();
        if (batchTotal != productQuantity) {
            throw conflict("Product and batch totals differ; reconcile inventory before transfer");
        }
    }

    private void recordBatchMovement(PharmacyBatch batch, User user, String type, int delta,
                                    int before, int after, PharmacyStockTransfer transfer, String note) {
        PharmacyBatchMovement movement = new PharmacyBatchMovement();
        movement.setTenant(batch.getTenant());
        movement.setProduct(batch.getProduct());
        movement.setBatch(batch);
        movement.setUser(user);
        movement.setMovementType(type);
        movement.setDeltaQuantity(delta);
        movement.setBeforeQuantity(before);
        movement.setAfterQuantity(after);
        movement.setReferenceType("PHARMACY_TRANSFER");
        movement.setReferenceId(String.valueOf(transfer.getId()));
        movement.setNote(note);
        batchMovementRepository.save(movement);
    }

    private void recordInventoryMovement(Product product, User user, InventoryMovement.MovementType type,
                                         int delta, int before, int after, PharmacyStockTransfer transfer) {
        InventoryMovement movement = new InventoryMovement();
        movement.setProduct(product);
        movement.setTenant(product.getTenant());
        movement.setUser(user);
        movement.setMovementType(type);
        movement.setDeltaQty(delta);
        movement.setBeforeQty(before);
        movement.setAfterQty(after);
        movement.setReferenceType("PHARMACY_TRANSFER");
        movement.setReferenceId(String.valueOf(transfer.getId()));
        movement.setNote("Inter-store batch stock transfer");
        inventoryMovementRepository.save(movement);
    }

    private Map<String, Object> transferView(PharmacyStockTransfer transfer, boolean replayed,
                                             boolean includeItems) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", transfer.getId());
        view.put("sourceTenantId", transfer.getSourceTenant().getId());
        view.put("destinationTenantId", transfer.getDestinationTenant().getId());
        view.put("status", transfer.getStatus());
        view.put("createdAt", transfer.getCreatedAt());
        view.put("dispatchedAt", transfer.getDispatchedAt());
        view.put("receivedAt", transfer.getReceivedAt());
        view.put("idempotentReplay", replayed);
        if (includeItems) {
            view.put("items", transfer.getItems().stream().map(item -> {
                Map<String, Object> itemView = new LinkedHashMap<>();
                itemView.put("id", item.getId());
                itemView.put("sourceBatchId", item.getSourceBatch().getId());
                itemView.put("destinationBatchId", item.getDestinationBatch() == null
                        ? null : item.getDestinationBatch().getId());
                itemView.put("productSku", item.getProductSku());
                itemView.put("productName", item.getProductName());
                itemView.put("productSetSize", item.getProductSetSize());
                itemView.put("batchNumber", item.getBatchNumber());
                itemView.put("expiryDate", item.getExpiryDate());
                itemView.put("quantity", item.getQuantity());
                itemView.put("receivedQuantity", item.getReceivedQuantity());
                itemView.put("discrepancyReason", item.getDiscrepancyReason());
                return itemView;
            }).toList());
        }
        return view;
    }

    private RequestContext requireContext() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) throw denied();
        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(this::denied);
        if (tenant.getStoreType() == null || !tenant.getStoreType().usesPharmacyInventory()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pharmacy inventory is not enabled");
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        String principal = authentication == null ? null : authentication.getName();
        User user = principal == null ? null : userRepository.findByEmail(principal)
                .or(() -> userRepository.findByUsername(principal)).orElse(null);
        if (user == null || user.getTenant() == null || !tenantId.equals((long) user.getTenant().getId())
                || user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())) {
            throw denied();
        }
        return new RequestContext(tenantId, tenant, user,
                UserRolePolicy.canManagePharmacyInventory(user.getRole()));
    }

    private String normalizeKey(String key) {
        String result = key == null ? "" : key.trim();
        if (result.isEmpty() || result.length() > 120) {
            throw badRequest("Idempotency-Key is required and must be at most 120 characters");
        }
        return result;
    }

    private String requestHash(PharmacyStockTransferCreateRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    request.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private int checkedAdd(int left, int right) {
        try {
            return Math.addExact(left, right);
        } catch (ArithmeticException ex) {
            throw conflict("Stock quantity limit exceeded");
        }
    }

    private int checkedSubtract(int left, int right) {
        try {
            return Math.subtractExact(left, right);
        } catch (ArithmeticException ex) {
            throw conflict("Stock quantity limit exceeded");
        }
    }

    private int safePageSize(int size) {
        return size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
    }

    private ResponseStatusException denied() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
    }
    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private record RequestContext(Long tenantId, Tenant tenant, User user, boolean writeAllowed) { }
}
