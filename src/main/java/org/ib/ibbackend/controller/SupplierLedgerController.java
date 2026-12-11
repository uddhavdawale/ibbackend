package org.ib.ibbackend.controller;

import org.ib.ibbackend.dto.SupplierLedgerResponse;
import org.ib.ibbackend.service.SupplierLedgerService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/supplier-ledger")
public class SupplierLedgerController {
    private final SupplierLedgerService supplierLedgerService;

    public SupplierLedgerController(SupplierLedgerService supplierLedgerService) {
        this.supplierLedgerService = supplierLedgerService;
    }

    @GetMapping
    public SupplierLedgerResponse getLedger(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String supplierKey,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return supplierLedgerService.getLedger(page, size, search, supplierKey, from, to);
    }

    @GetMapping(value = "/export", produces = "text/csv")
    public ResponseEntity<StreamingResponseBody> export(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String supplierKey,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        SupplierLedgerService.AccessScope scope = supplierLedgerService.requireAuthorizedScope();
        StreamingResponseBody stream = output -> {
            try {
                supplierLedgerService.writeCsv(scope, search, supplierKey, from, to, output);
            } catch (IOException exception) {
                throw new SupplierLedgerService.CsvWriteException(exception);
            }
        };
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.setContentDisposition(
                ContentDisposition.attachment().filename("supplier-ledger.csv").build());
        headers.setCacheControl("no-store");
        headers.setPragma("no-cache");
        return ResponseEntity.ok().headers(headers).body(stream);
    }
}
