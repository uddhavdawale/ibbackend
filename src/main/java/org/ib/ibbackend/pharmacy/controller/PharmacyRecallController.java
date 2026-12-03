package org.ib.ibbackend.pharmacy.controller;

import jakarta.validation.Valid;
import org.ib.ibbackend.pharmacy.dto.PharmacyRecallCreateRequest;
import org.ib.ibbackend.pharmacy.service.PharmacyRecallService;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/pharmacy/inventory/recalls")
public class PharmacyRecallController {
    private final PharmacyRecallService recallService;

    public PharmacyRecallController(PharmacyRecallService recallService) {
        this.recallService = recallService;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createRecall(
            @Valid @RequestBody PharmacyRecallCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        Map<String, Object> response = recallService.createRecall(request, idempotencyKey);
        boolean replayed = Boolean.TRUE.equals(response.get("idempotentReplay"));
        return ResponseEntity.status(replayed ? HttpStatus.OK : HttpStatus.CREATED)
                .header("Idempotency-Replayed", String.valueOf(replayed))
                .body(response);
    }

    @GetMapping
    public Page<Map<String, Object>> listRecalls(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return recallService.listRecalls(page, size);
    }

    @GetMapping("/{recallId}")
    public Map<String, Object> getRecall(@PathVariable Long recallId) {
        return recallService.getRecall(recallId);
    }

    @PostMapping("/{recallId}/batches/{recallBatchId}/release")
    public Map<String, Object> releaseRecallBatch(@PathVariable Long recallId,
                                                  @PathVariable Long recallBatchId) {
        return recallService.releaseRecallBatch(recallId, recallBatchId);
    }
}
