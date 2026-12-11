package org.ib.ibbackend.controller;

import jakarta.validation.Valid;
import org.ib.ibbackend.dto.Gstr1ManualEntryRequest;
import org.ib.ibbackend.dto.Gstr1ManualEntryResponse;
import org.ib.ibbackend.service.AuditLogService;
import org.ib.ibbackend.service.Gstr1ManualEntryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.concurrent.TimeUnit;

@RestController
@CrossOrigin(originPatterns = "*")
@RequestMapping("/api/gst/gstr1/manual-entries")
public class Gstr1ManualEntryController {
    private final Gstr1ManualEntryService entryService;

    @Autowired(required = false)
    private AuditLogService auditLogService;

    public Gstr1ManualEntryController(Gstr1ManualEntryService entryService) {
        this.entryService = entryService;
    }

    @GetMapping
    public ResponseEntity<List<Gstr1ManualEntryResponse>> list(@RequestParam String period) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().mustRevalidate().cachePrivate().sMaxAge(0, TimeUnit.SECONDS))
                .body(entryService.list(period));
    }

    @PostMapping
    public ResponseEntity<Gstr1ManualEntryResponse> create(
            @Valid @RequestBody Gstr1ManualEntryRequest request) {
        Gstr1ManualEntryResponse response = entryService.create(request);
        auditSuccess("GST_GSTR1_ENTRY_CREATE", response.id(), response.section());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PutMapping("/{id}")
    public ResponseEntity<Gstr1ManualEntryResponse> update(
            @PathVariable Long id,
            @Valid @RequestBody Gstr1ManualEntryRequest request) {
        Gstr1ManualEntryResponse response = entryService.update(id, request);
        auditSuccess("GST_GSTR1_ENTRY_UPDATE", response.id(), response.section());
        return ResponseEntity.ok().body(response);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        entryService.delete(id);
        auditSuccess("GST_GSTR1_ENTRY_DELETE", id, "Manual GSTR-1 entry removed");
        return ResponseEntity.noContent().build();
    }

    private void auditSuccess(String action, Long entryId, String section) {
        if (auditLogService != null) {
            auditLogService.success(action, String.valueOf(entryId), "Section: " + section);
        }
    }
}
