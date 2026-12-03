package org.ib.ibbackend.pharmacy.controller;

import jakarta.validation.Valid;
import org.ib.ibbackend.pharmacy.dto.PharmacyStockTransferCreateRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyStockTransferReceiveRequest;
import org.ib.ibbackend.pharmacy.service.PharmacyStockTransferService;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/pharmacy/inventory/transfers")
public class PharmacyStockTransferController {
    private final PharmacyStockTransferService transferService;

    public PharmacyStockTransferController(PharmacyStockTransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> createTransfer(
            @Valid @RequestBody PharmacyStockTransferCreateRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        Map<String, Object> response = transferService.createTransfer(request, idempotencyKey);
        boolean replayed = Boolean.TRUE.equals(response.get("idempotentReplay"));
        return ResponseEntity.status(replayed ? HttpStatus.OK : HttpStatus.CREATED)
                .header("Idempotency-Replayed", String.valueOf(replayed))
                .body(response);
    }

    @GetMapping
    public Page<Map<String, Object>> listTransfers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return transferService.listTransfers(page, size);
    }

    @GetMapping("/{transferId}")
    public Map<String, Object> getTransfer(@PathVariable Long transferId) {
        return transferService.getTransfer(transferId);
    }

    @PostMapping("/{transferId}/dispatch")
    public Map<String, Object> dispatchTransfer(@PathVariable Long transferId) {
        return transferService.dispatchTransfer(transferId);
    }

    @PostMapping("/{transferId}/receive")
    public Map<String, Object> receiveTransfer(@PathVariable Long transferId,
                                               @Valid @RequestBody PharmacyStockTransferReceiveRequest request) {
        return transferService.receiveTransfer(transferId, request);
    }

    @PostMapping("/{transferId}/cancel")
    public Map<String, Object> cancelTransfer(@PathVariable Long transferId) {
        return transferService.cancelTransfer(transferId);
    }
}
