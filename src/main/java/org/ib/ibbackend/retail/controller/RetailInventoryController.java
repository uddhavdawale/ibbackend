package org.ib.ibbackend.retail.controller;

import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.retail.dto.RetailInventoryMovementResponse;
import org.ib.ibbackend.retail.service.RetailInventoryMovementService;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/retail/inventory")
public class RetailInventoryController {
    private final RetailInventoryMovementService movementService;

    public RetailInventoryController(RetailInventoryMovementService movementService) {
        this.movementService = movementService;
    }

    @GetMapping("/movements")
    public Page<RetailInventoryMovementResponse> listMovements(
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) InventoryMovement.MovementType movementType,
            @RequestParam(required = false) String referenceType,
            @RequestParam(required = false) String referenceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return movementService.listMovements(productId, movementType, referenceType, referenceId,
                from, to, page, size);
    }
}
