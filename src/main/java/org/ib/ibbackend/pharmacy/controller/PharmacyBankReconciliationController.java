package org.ib.ibbackend.pharmacy.controller;

import jakarta.validation.Valid;
import org.ib.ibbackend.pharmacy.dto.PharmacyBankStatementIgnoreRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyBankStatementImportRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyBankStatementMatchRequest;
import org.ib.ibbackend.pharmacy.service.PharmacyBankReconciliationService;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/pharmacy/procurement/reconciliations")
public class PharmacyBankReconciliationController {
    private final PharmacyBankReconciliationService reconciliationService;

    public PharmacyBankReconciliationController(PharmacyBankReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    @PostMapping("/bank-statements")
    public ResponseEntity<Map<String, Object>> importBankStatement(
            @Valid @RequestBody PharmacyBankStatementImportRequest request,
            @RequestHeader("Idempotency-Key") String idempotencyKey) {
        Map<String, Object> response = reconciliationService.importStatement(request, idempotencyKey);
        boolean replayed = Boolean.TRUE.equals(response.get("idempotentReplay"));
        return ResponseEntity.status(replayed ? HttpStatus.OK : HttpStatus.CREATED)
                .header("Idempotency-Replayed", String.valueOf(replayed))
                .body(response);
    }

    @GetMapping("/bank-statements")
    public Page<Map<String, Object>> listBankStatements(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return reconciliationService.listStatements(page, size);
    }

    @GetMapping("/bank-statements/{statementId}")
    public Map<String, Object> getBankStatement(@PathVariable Long statementId) {
        return reconciliationService.getStatement(statementId);
    }

    @PostMapping("/bank-statements/{statementId}/lines/{lineId}/match")
    public Map<String, Object> matchSupplierPayment(
            @PathVariable Long statementId,
            @PathVariable Long lineId,
            @Valid @RequestBody PharmacyBankStatementMatchRequest request) {
        return reconciliationService.matchPayment(statementId, lineId, request.supplierPaymentId());
    }

    @PostMapping("/bank-statements/{statementId}/lines/{lineId}/ignore")
    public Map<String, Object> ignoreStatementLine(
            @PathVariable Long statementId,
            @PathVariable Long lineId,
            @Valid @RequestBody PharmacyBankStatementIgnoreRequest request) {
        return reconciliationService.ignoreLine(statementId, lineId, request);
    }

    @PostMapping("/bank-statements/{statementId}/complete")
    public Map<String, Object> completeBankStatement(@PathVariable Long statementId) {
        return reconciliationService.completeStatement(statementId);
    }
}
