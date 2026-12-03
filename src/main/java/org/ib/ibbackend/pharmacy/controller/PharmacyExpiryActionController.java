package org.ib.ibbackend.pharmacy.controller;

import jakarta.validation.Valid;
import org.ib.ibbackend.pharmacy.dto.PharmacyExpiryActionCreateRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyExpiryActionUpdateRequest;
import org.ib.ibbackend.pharmacy.entity.PharmacyExpiryActionStatus;
import org.ib.ibbackend.pharmacy.service.PharmacyExpiryActionService;
import org.springframework.data.domain.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api/pharmacy/inventory/expiry-actions")
public class PharmacyExpiryActionController {
    private final PharmacyExpiryActionService actionService;

    public PharmacyExpiryActionController(PharmacyExpiryActionService actionService) {
        this.actionService = actionService;
    }

    @GetMapping("/candidates")
    public Page<Map<String, Object>> listCandidates(
            @RequestParam(defaultValue = "90") int withinDays,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return actionService.listCandidates(withinDays, page, size);
    }

    @GetMapping("/reminders")
    public Page<Map<String, Object>> listDueReminders(
            @RequestParam(defaultValue = "7") int withinDays,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return actionService.listDueReminders(withinDays, page, size);
    }

    @GetMapping
    public Page<Map<String, Object>> listActions(
            @RequestParam(required = false) PharmacyExpiryActionStatus status,
            @RequestParam(required = false) Long assignedUserId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueTo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return actionService.listActions(status, assignedUserId, dueFrom, dueTo, page, size);
    }

    @GetMapping("/{id}")
    public Map<String, Object> getAction(@PathVariable Long id) {
        return actionService.getAction(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createAction(@Valid @RequestBody PharmacyExpiryActionCreateRequest request) {
        return actionService.createAction(request);
    }

    @PutMapping("/{id}")
    public Map<String, Object> updateAction(@PathVariable Long id,
                                             @Valid @RequestBody PharmacyExpiryActionUpdateRequest request) {
        return actionService.updateAction(id, request);
    }
}
