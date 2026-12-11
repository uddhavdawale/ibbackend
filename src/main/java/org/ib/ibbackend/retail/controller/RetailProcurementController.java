package org.ib.ibbackend.retail.controller;

import jakarta.validation.Valid;
import org.ib.ibbackend.retail.dto.*;
import org.ib.ibbackend.retail.service.RetailProcurementService;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/retail/procurement")
public class RetailProcurementController {
    private final RetailProcurementService procurementService;

    public RetailProcurementController(RetailProcurementService procurementService) {
        this.procurementService = procurementService;
    }

    @PostMapping("/suppliers")
    public ResponseEntity<Map<String, Object>> createSupplier(@Valid @RequestBody RetailSupplierRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(procurementService.createSupplier(request));
    }

    @GetMapping("/suppliers")
    public Page<Map<String, Object>> listSuppliers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return procurementService.listSuppliers(page, size);
    }

    @GetMapping("/products")
    public Page<Map<String, Object>> listProducts(
            @RequestParam(defaultValue = "") String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return procurementService.listProducts(search, page, size);
    }

    @PutMapping("/suppliers/{supplierId}")
    public Map<String, Object> updateSupplier(@PathVariable Long supplierId,
                                               @Valid @RequestBody RetailSupplierRequest request) {
        return procurementService.updateSupplier(supplierId, request);
    }

    @GetMapping("/suppliers/{supplierId}/payables")
    public Map<String, Object> getSupplierPayables(@PathVariable Long supplierId) {
        return procurementService.getSupplierPayables(supplierId);
    }

    @GetMapping("/suppliers/{supplierId}/ledger")
    public Map<String, Object> getSupplierLedger(
            @PathVariable Long supplierId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return procurementService.getSupplierLedger(supplierId, page, size);
    }

    @PostMapping("/purchase-orders")
    public ResponseEntity<Map<String, Object>> createPurchaseOrder(
            @Valid @RequestBody RetailPurchaseOrderRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(procurementService.createPurchaseOrder(request));
    }

    @GetMapping("/purchase-orders/number")
    public Map<String, String> generatePurchaseOrderNumber() {
        return Map.of("purchaseOrderNumber", procurementService.generatePurchaseOrderNumber());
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
            @Valid @RequestBody RetailPurchaseReceiveRequest request,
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
            @Valid @RequestBody RetailSupplierInvoiceRequest request) {
        return procurementService.recordSupplierInvoice(orderId, request);
    }

    @PostMapping("/purchase-orders/{orderId}/payments")
    public ResponseEntity<Map<String, Object>> paySupplier(
            @PathVariable Long orderId,
            @Valid @RequestBody RetailSupplierPaymentRequest request,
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
            @Valid @RequestBody RetailSupplierReturnRequest request,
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
