package org.ib.ibbackend.controller;

import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.InvoiceRepository;
import org.ib.ibbackend.service.AuditLogService;
import org.ib.ibbackend.service.Gstr1PreparationService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@CrossOrigin(originPatterns = "*")
@RequestMapping("/api/gst")
public class GSTController {

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired(required = false)
    private AuditLogService auditLogService;

    @Autowired
    private Gstr1PreparationService gstr1PreparationService;

    private void auditSuccess(String action, String resourceId, String detail) {
        if (auditLogService != null) {
            auditLogService.success(action, resourceId, detail);
        }
    }

    @GetMapping("/gstr1/prepare")
    public ResponseEntity<Map<String, Object>> prepareGstr1(@RequestParam String period) {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new org.springframework.security.access.AccessDeniedException("Access denied");
        }

        Map<String, Object> report = gstr1PreparationService.prepare(tenantId, period);
        auditSuccess("GST_GSTR1_PREVIEW", period, "GSTR-1 preparation preview generated");
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().mustRevalidate().cachePrivate().sMaxAge(0, TimeUnit.SECONDS))
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header(HttpHeaders.EXPIRES, "0")
                .body(report);
    }

    @GetMapping("/summary")
    public ResponseEntity<Map<String, Object>> getSummary() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new org.springframework.security.access.AccessDeniedException("Access denied");
        }

        String period = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyy-MM"));
        BigDecimal totalSales = invoiceRepository.getTotalRevenueByTenantId(tenantId);
        BigDecimal taxCollected = invoiceRepository.getTotalGstAmountByTenantId(tenantId);

        Map<String, Object> summary = new HashMap<>();
        summary.put("period", period);
        summary.put("totalSales", totalSales != null ? totalSales.intValue() : 0);
        summary.put("taxCollected", taxCollected.intValue());
        summary.put("returnsFiled", null);
        summary.put("pendingFiling", null);
        summary.put("filingStatusTracked", false);
        auditSuccess("EXPORT_DOWNLOAD", "gst-summary", "GST summary fetched");
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().mustRevalidate().cachePrivate().sMaxAge(0, TimeUnit.SECONDS))
            .header(HttpHeaders.PRAGMA, "no-cache")
            .header(HttpHeaders.EXPIRES, "0")
            .body(summary);
    }

    @GetMapping("/filings")
    public ResponseEntity<Map<String, String>> getFilings() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new org.springframework.security.access.AccessDeniedException("Access denied");
        }

        return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED)
                .cacheControl(CacheControl.noStore().mustRevalidate().cachePrivate().sMaxAge(0, TimeUnit.SECONDS))
                .header(HttpHeaders.PRAGMA, "no-cache")
                .header(HttpHeaders.EXPIRES, "0")
                .body(Map.of("message", "GST portal filing status is not synchronized with this application."));
    }
}
