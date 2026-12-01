package org.ib.ibbackend.controller;

import org.ib.ibbackend.dto.SalesLedgerResponse;
import org.ib.ibbackend.service.SalesLedgerService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/sales/ledger")
public class SalesLedgerController {
    private final SalesLedgerService salesLedgerService;

    public SalesLedgerController(SalesLedgerService salesLedgerService) {
        this.salesLedgerService = salesLedgerService;
    }

    @GetMapping
    public SalesLedgerResponse getLedger(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String billType,
            @RequestParam(required = false) String paymentStatus,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return salesLedgerService.getLedger(page, size, search, billType, paymentStatus, from, to);
    }
}
