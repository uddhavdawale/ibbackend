package org.ib.ibbackend.pharmacy.controller;

import jakarta.validation.Valid;
import org.ib.ibbackend.pharmacy.dto.PharmacyBatchWriteOffRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyBatchVerificationRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyCustomerReturnReleaseRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyExpiredBatchDisposalRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyStocktakeRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyStockReceiptRequest;
import org.ib.ibbackend.pharmacy.service.PharmacyInventoryService;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api/pharmacy/inventory")
public class PharmacyInventoryController {

    private final PharmacyInventoryService pharmacyInventoryService;

    public PharmacyInventoryController(PharmacyInventoryService pharmacyInventoryService) {
        this.pharmacyInventoryService = pharmacyInventoryService;
    }

    @PostMapping("/receipts")
    public ResponseEntity<Map<String, Object>> receiveStock(
            @Valid @RequestBody PharmacyStockReceiptRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        var receipt = pharmacyInventoryService.receiveStock(request, idempotencyKey);
        var batch = receipt.batch();
        Map<String, Object> response = Map.of(
                "success", true,
                "batchId", batch.getId(),
                "productId", batch.getProduct().getId(),
                "batchNumber", batch.getBatchNumber(),
                "expiryDate", batch.getExpiryDate(),
                "availableQuantity", batch.getAvailableQuantity(),
                "inventoryUnit", batch.getProduct().getInventoryUnit(),
                "idempotentReplay", receipt.replayed()
        );
        return ResponseEntity.ok().header("Idempotency-Replayed",
                String.valueOf(receipt.replayed())).body(response);
    }

    @GetMapping("/batches")
    public Page<Map<String, Object>> listBatches(
            @RequestParam(required = false) Long productId,
            @RequestParam(defaultValue = "false") boolean includeEmpty,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expiryBefore,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return pharmacyInventoryService.listBatches(productId, includeEmpty, expiryBefore, page, size);
    }

    @GetMapping("/alerts")
    public Map<String, Object> getAlerts(@RequestParam(defaultValue = "90") int expiryWindowDays) {
        return pharmacyInventoryService.getAlerts(expiryWindowDays);
    }

    @GetMapping("/replenishment-recommendations")
    public Page<Map<String, Object>> listReplenishmentRecommendations(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return pharmacyInventoryService.listReplenishmentRecommendations(page, size);
    }

    @GetMapping("/replenishment-recommendations/forecast")
    public Page<Map<String, Object>> listReplenishmentForecast(
            @RequestParam(defaultValue = "14") int coverageDays,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return pharmacyInventoryService.listReplenishmentForecast(coverageDays, page, size);
    }

    @GetMapping("/movements")
    public Page<Map<String, Object>> listMovements(
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return pharmacyInventoryService.listMovements(productId, from, to, page, size);
    }

    @GetMapping("/write-offs")
    public Page<Map<String, Object>> listWriteOffs(
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return pharmacyInventoryService.listWriteOffs(productId, from, to, page, size);
    }

    @GetMapping("/expired-disposals")
    public Page<Map<String, Object>> listExpiredDisposals(
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return pharmacyInventoryService.listExpiredDisposals(productId, from, to, page, size);
    }

    @GetMapping("/stocktakes")
    public Page<Map<String, Object>> listStocktakes(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return pharmacyInventoryService.listStocktakes(page, size);
    }

    @GetMapping("/stocktakes/{id}")
    public Map<String, Object> getStocktake(@PathVariable Long id) {
        return pharmacyInventoryService.getStocktake(id);
    }

    @PostMapping("/stocktakes")
    public Map<String, Object> createStocktake(
            @Valid @RequestBody PharmacyStocktakeRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return pharmacyInventoryService.createStocktake(request, idempotencyKey);
    }

    @GetMapping("/held-customer-returns")
    public Page<Map<String, Object>> listHeldCustomerReturns(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return pharmacyInventoryService.listHeldCustomerReturns(page, size);
    }

    @PostMapping("/batches/{id}/write-off")
    public Map<String, Object> writeOffBatch(@PathVariable Long id,
                                              @Valid @RequestBody PharmacyBatchWriteOffRequest request) {
        return pharmacyInventoryService.writeOffBatch(id, request.quantity(), request.reason());
    }

    @PostMapping("/batches/{id}/dispose-expired")
    public Map<String, Object> disposeExpiredBatch(
            @PathVariable Long id,
            @Valid @RequestBody PharmacyExpiredBatchDisposalRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return pharmacyInventoryService.disposeExpiredBatch(id, request, idempotencyKey);
    }

    @PostMapping("/batches/{id}/verify")
    public Map<String, Object> verifyLegacyBatch(@PathVariable Long id,
                                                  @Valid @RequestBody PharmacyBatchVerificationRequest request,
                                                  @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return pharmacyInventoryService.verifyLegacyBatch(id, request, idempotencyKey);
    }

    @PostMapping("/batches/{id}/release-customer-return")
    public Map<String, Object> releaseCustomerReturnBatch(
            @PathVariable Long id,
            @Valid @RequestBody PharmacyCustomerReturnReleaseRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        return pharmacyInventoryService.releaseCustomerReturnBatch(id, request, idempotencyKey);
    }
}
