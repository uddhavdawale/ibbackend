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
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.PageImpl;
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
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

@Service
public class PharmacyRecallService {
    private static final int MAX_PAGE_SIZE = 100;

    private final PharmacyRecallRepository recallRepository;
    private final PharmacyRecallBatchRepository recallBatchRepository;
    private final PharmacyBatchRepository batchRepository;
    private final PharmacyBatchMovementRepository movementRepository;
    private final ProductRepository productRepository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;

    public PharmacyRecallService(PharmacyRecallRepository recallRepository,
                                 PharmacyRecallBatchRepository recallBatchRepository,
                                 PharmacyBatchRepository batchRepository,
                                 PharmacyBatchMovementRepository movementRepository,
                                 ProductRepository productRepository,
                                 TenantRepository tenantRepository,
                                 UserRepository userRepository) {
        this.recallRepository = recallRepository;
        this.recallBatchRepository = recallBatchRepository;
        this.batchRepository = batchRepository;
        this.movementRepository = movementRepository;
        this.productRepository = productRepository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public Map<String, Object> createRecall(PharmacyRecallCreateRequest request, String idempotencyKey) {
        RequestContext context = requireWriterContext();
        String key = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (key.isEmpty() || key.length() > 120) {
            throw badRequest("Idempotency-Key is required and must be at most 120 characters");
        }
        LinkedHashSet<Long> distinctBatchIds = new LinkedHashSet<>(request.batchIds());
        if (distinctBatchIds.size() != request.batchIds().size()) {
            throw badRequest("A batch may appear only once in a recall");
        }
        String hash = requestHash(request);
        var existing = recallRepository.findByTenantIdAndIdempotencyKey(context.tenantId(), key);
        if (existing.isPresent()) {
            PharmacyRecall previous = existing.get();
            if (!previous.getRequestHash().equals(hash)) {
                throw conflict("Idempotency-Key was already used with a different recall");
            }
            return recallView(previous, true);
        }
        String recallReference = request.recallReference().trim();
        if (recallRepository.existsByTenantIdAndRecallReference(context.tenantId(), recallReference)) {
            throw conflict("Recall reference already exists in this store");
        }

        Product product = productRepository.findByIdAndTenantIdForUpdate(
                        request.productId(), context.tenantId())
                .orElseThrow(() -> notFound("Product not found"));
        long batchTotal = batchRepository.sumQuantityByTenantAndProduct(
                context.tenantId(), product.getId());
        if (batchTotal != (product.getQuantity() == null ? 0 : product.getQuantity())) {
            throw conflict("Product and batch totals differ; reconcile stock before opening a recall");
        }

        List<PharmacyBatch> batches = new ArrayList<>();
        List<Long> lockOrder = distinctBatchIds.stream().sorted().toList();
        for (Long batchId : lockOrder) {
            PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(batchId, context.tenantId())
                    .orElseThrow(() -> notFound("Recall batch not found"));
            if (!product.getId().equals(batch.getProduct().getId())) {
                throw badRequest("Every recalled batch must belong to the selected product");
            }
            if (batch.getAvailableQuantity() == null || batch.getAvailableQuantity() <= 0
                    || !batch.isSaleable()) {
                throw conflict("Only positive, currently saleable batches can be placed on recall hold");
            }
            if (recallBatchRepository.existsByTenantIdAndBatchIdAndStatus(
                    context.tenantId(), batchId, PharmacyRecallBatch.Status.HELD)) {
                throw conflict("A batch already has an active product recall");
            }
            batches.add(batch);
        }

        PharmacyRecall recall = new PharmacyRecall();
        recall.setTenant(context.tenant());
        recall.setProduct(product);
        recall.setCreatedBy(context.user());
        recall.setRecallReference(recallReference);
        recall.setReason(request.reason().trim());
        recall.setIdempotencyKey(key);
        recall.setRequestHash(hash);
        recall = recallRepository.saveAndFlush(recall);

        for (PharmacyBatch batch : batches) {
            int before = batch.getAvailableQuantity();
            batch.setSaleable(false);
            batchRepository.save(batch);
            PharmacyRecallBatch recallBatch = new PharmacyRecallBatch();
            recallBatch.setRecall(recall);
            recallBatch.setBatch(batch);
            recallBatch.setTenantId(Math.toIntExact(context.tenantId()));
            recallBatch.setQuantityAtHold(before);
            recallBatchRepository.save(recallBatch);
            recordMovement(batch, context.user(), "RECALL_HOLD", recall, before,
                    "Batch removed from sale while recall is investigated");
        }
        return recallView(recall, false);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listRecalls(int page, int size) {
        Long tenantId = requireWriterContext().tenantId();
        Pageable pageable = PageRequest.of(Math.max(0, page), safePageSize(size),
                Sort.by("createdAt").descending());
        Page<PharmacyRecall> recalls = recallRepository.findByTenantId(tenantId, pageable);
        List<Map<String, Object>> content = recalls.getContent().stream()
                .map(recall -> recallView(recall, false, false)).toList();
        return new PageImpl<>(content, pageable, recalls.getTotalElements());
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getRecall(Long recallId) {
        Long tenantId = requireWriterContext().tenantId();
        return recallView(recallRepository.findByIdAndTenantId(recallId, tenantId)
                .orElseThrow(() -> notFound("Recall not found")), false);
    }

    @Transactional
    public Map<String, Object> releaseRecallBatch(Long recallId, Long recallBatchId) {
        RequestContext context = requireWriterContext();
        PharmacyRecall recall = recallRepository.findByIdAndTenantIdForUpdate(recallId, context.tenantId())
                .orElseThrow(() -> notFound("Recall not found"));
        if (recall.getStatus() != PharmacyRecall.Status.OPEN) {
            throw conflict("Resolved recalls cannot be changed");
        }
        PharmacyRecallBatch recallBatch = recallBatchRepository
                .findByIdAndRecallAndTenantForUpdate(recallBatchId, recallId, context.tenantId())
                .orElseThrow(() -> notFound("Recall batch not found"));
        if (recallBatch.getStatus() != PharmacyRecallBatch.Status.HELD) {
            throw conflict("Recall batch is already resolved");
        }
        PharmacyBatch batch = batchRepository.findByIdAndTenantIdForUpdate(
                        recallBatch.getBatch().getId(), context.tenantId())
                .orElseThrow(() -> notFound("Recall batch not found"));
        Instant now = Instant.now();
        if (batch.getAvailableQuantity() == null || batch.getAvailableQuantity() <= 0) {
            recallBatch.setStatus(PharmacyRecallBatch.Status.DEPLETED);
        } else {
            if (batch.getExpiryDate() != null && batch.getExpiryDate().isBefore(LocalDate.now())) {
                throw conflict("Expired stock cannot be released from recall; use the disposal workflow");
            }
            batch.setSaleable(true);
            batchRepository.save(batch);
            recallBatch.setStatus(PharmacyRecallBatch.Status.RELEASED);
            recordMovement(batch, context.user(), "RECALL_HOLD_RELEASE", recall,
                    batch.getAvailableQuantity(), "Recall cleared; remaining stock released for sale");
        }
        recallBatch.setResolvedBy(context.user().getId());
        recallBatch.setResolvedAt(now);
        recallBatchRepository.save(recallBatch);
        if (recallBatchRepository.countByRecallIdAndStatus(
                recallId, PharmacyRecallBatch.Status.HELD) == 0) {
            recall.setStatus(PharmacyRecall.Status.RESOLVED);
            recall.setResolvedAt(now);
            recallRepository.save(recall);
        }
        return recallView(recall, false);
    }

    private void recordMovement(PharmacyBatch batch, User user, String type, PharmacyRecall recall,
                                int quantity, String note) {
        PharmacyBatchMovement movement = new PharmacyBatchMovement();
        movement.setTenant(batch.getTenant());
        movement.setProduct(batch.getProduct());
        movement.setBatch(batch);
        movement.setUser(user);
        movement.setMovementType(type);
        movement.setDeltaQuantity(0);
        movement.setBeforeQuantity(quantity);
        movement.setAfterQuantity(quantity);
        movement.setReferenceType("PRODUCT_RECALL");
        movement.setReferenceId(String.valueOf(recall.getId()));
        movement.setNote(note);
        movementRepository.save(movement);
    }

    private Map<String, Object> recallView(PharmacyRecall recall, boolean replayed) {
        return recallView(recall, replayed, true);
    }

    private Map<String, Object> recallView(PharmacyRecall recall, boolean replayed, boolean includeBatches) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", recall.getId());
        view.put("productId", recall.getProduct().getId());
        view.put("productName", recall.getProduct().getName());
        view.put("sku", recall.getProduct().getSku());
        view.put("recallReference", recall.getRecallReference());
        view.put("reason", recall.getReason());
        view.put("status", recall.getStatus());
        view.put("createdAt", recall.getCreatedAt());
        view.put("resolvedAt", recall.getResolvedAt());
        view.put("idempotentReplay", replayed);
        if (includeBatches) {
            view.put("batches", recallBatchRepository.findByRecallIdOrderById(recall.getId())
                    .stream().map(this::recallBatchView).toList());
        }
        return view;
    }

    private Map<String, Object> recallBatchView(PharmacyRecallBatch recallBatch) {
        Map<String, Object> view = new LinkedHashMap<>();
        PharmacyBatch batch = recallBatch.getBatch();
        view.put("recallBatchId", recallBatch.getId());
        view.put("batchId", batch.getId());
        view.put("batchNumber", batch.getBatchNumber());
        view.put("expiryDate", batch.getExpiryDate());
        view.put("quantityAtHold", recallBatch.getQuantityAtHold());
        view.put("availableQuantity", batch.getAvailableQuantity());
        view.put("status", recallBatch.getStatus());
        view.put("resolvedAt", recallBatch.getResolvedAt());
        return view;
    }

    private RequestContext requireWriterContext() {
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
                || user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())
                || !UserRolePolicy.canManagePharmacyInventory(user.getRole())) {
            throw denied();
        }
        return new RequestContext(tenantId, tenant, user);
    }

    private ResponseStatusException denied() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
    }

    private String requestHash(PharmacyRecallCreateRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    request.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private int safePageSize(int size) {
        return size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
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

    private record RequestContext(Long tenantId, Tenant tenant, User user) { }
}
