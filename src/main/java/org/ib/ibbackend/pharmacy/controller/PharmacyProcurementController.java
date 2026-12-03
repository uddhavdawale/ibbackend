package org.ib.ibbackend.pharmacy.controller;

import jakarta.validation.Valid;
import org.ib.ibbackend.pharmacy.dto.*;
import org.ib.ibbackend.pharmacy.service.PharmacyProcurementService;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/pharmacy/procurement")
public class PharmacyProcurementController {
    private final PharmacyProcurementService procurementService;

    public PharmacyProcurementController(PharmacyProcurementService procurementService) {
        this.procurementService = procurementService;
    }

    @PostMapping("/suppliers")
    public ResponseEntity<Map<String, Object>> createSupplier(
            @Valid @RequestBody PharmacySupplierRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(procurementService.createSupplier(request));
    }

    @GetMapping("/suppliers")
    public org.springframework.data.domain.Page<Map<String, Object>> listSuppliers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return procurementService.listSuppliers(page, size);
    }

    @GetMapping("/suppliers/{supplierId}/payables")
    public Map<String, Object> getSupplierPayables(@PathVariable Long supplierId) {
        return procurementService.getSupplierPayables(supplierId);
    }

    @PutMapping("/suppliers/{supplierId}")
    public Map<String, Object> updateSupplier(@PathVariable Long supplierId,
                                               @Valid @RequestBody PharmacySupplierRequest request) {
        return procurementService.updateSupplier(supplierId, request);
    }

    @PostMapping("/purchase-orders")
    public ResponseEntity<Map<String, Object>> createPurchaseOrder(
            @Valid @RequestBody PharmacyPurchaseOrderRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(procurementService.createPurchaseOrder(request));
    }

    @GetMapping("/purchase-orders")
    public Page<Map<String, Object>> listPurchaseOrders(
            @RequestParam(required = false) Long supplierId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return procurementService.listPurchaseOrders(supplierId, page, size);
    }

    @GetMapping("/purchase-orders/{orderId}")
    public Map<String, Object> getPurchaseOrder(@PathVariable Long orderId) {
        return procurementService.getPurchaseOrder(orderId);
    }

    @PostMapping("/purchase-orders/{orderId}/receipts")
    public ResponseEntity<Map<String, Object>> receivePurchase(
            @PathVariable Long orderId,
            @Valid @RequestBody PharmacyPurchaseReceiveRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        Map<String, Object> response = procurementService.receivePurchase(orderId, request, idempotencyKey);
        HttpStatus status = Boolean.TRUE.equals(response.get("idempotentReplay"))
                ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header("Idempotency-Replayed", String.valueOf(response.get("idempotentReplay")))
                .body(response);
    }

    @PutMapping("/purchase-orders/{orderId}/invoice")
    public Map<String, Object> recordSupplierInvoice(
            @PathVariable Long orderId,
            @Valid @RequestBody PharmacySupplierInvoiceRequest request) {
        return procurementService.recordSupplierInvoice(orderId, request);
    }

    @PostMapping("/purchase-orders/{orderId}/payments")
    public ResponseEntity<Map<String, Object>> paySupplier(
            @PathVariable Long orderId,
            @Valid @RequestBody PharmacySupplierPaymentRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        Map<String, Object> response = procurementService.paySupplier(orderId, request, idempotencyKey);
        HttpStatus status = Boolean.TRUE.equals(response.get("idempotentReplay"))
                ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header("Idempotency-Replayed", String.valueOf(response.get("idempotentReplay")))
                .body(response);
    }

    @PostMapping("/purchase-orders/{orderId}/returns")
    public ResponseEntity<Map<String, Object>> returnToSupplier(
            @PathVariable Long orderId,
            @Valid @RequestBody PharmacySupplierReturnRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        Map<String, Object> response = procurementService.returnToSupplier(orderId, request, idempotencyKey);
        HttpStatus status = Boolean.TRUE.equals(response.get("idempotentReplay"))
                ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header("Idempotency-Replayed", String.valueOf(response.get("idempotentReplay")))
                .body(response);
    }

    @PostMapping("/purchase-orders/{orderId}/cancel")
    public Map<String, Object> cancelPurchaseOrder(@PathVariable Long orderId) {
        return procurementService.cancelPurchaseOrder(orderId);
    }
}
