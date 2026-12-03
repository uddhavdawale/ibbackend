package org.ib.ibbackend.pharmacy.controller;

import jakarta.validation.Valid;
import org.ib.ibbackend.pharmacy.dto.PharmacyComplianceReviewRequest;
import org.ib.ibbackend.pharmacy.service.PharmacyComplianceAdminService;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/pharmacy/compliance")
public class PharmacyComplianceController {
    private final PharmacyComplianceAdminService complianceAdminService;

    public PharmacyComplianceController(PharmacyComplianceAdminService complianceAdminService) {
        this.complianceAdminService = complianceAdminService;
    }

    @GetMapping("/sources")
    public List<Map<String, Object>> listSources() {
        return complianceAdminService.listSources();
    }

    @GetMapping("/updates")
    public Page<Map<String, Object>> listUpdates(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return complianceAdminService.listUpdates(page, size);
    }

    @GetMapping("/updates/{alertId}")
    public Map<String, Object> getUpdate(@PathVariable Long alertId) {
        return complianceAdminService.getUpdate(alertId);
    }

    @PostMapping("/updates/{alertId}/review")
    public Map<String, Object> reviewUpdate(@PathVariable Long alertId,
                                            @Valid @RequestBody PharmacyComplianceReviewRequest request) {
        return complianceAdminService.reviewUpdate(alertId, request);
    }
}
