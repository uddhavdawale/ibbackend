package org.ib.ibbackend.dto;

import java.time.Instant;
import java.util.Map;

public record Gstr1ManualEntryResponse(
        Long id,
        String period,
        String section,
        Map<String, String> values,
        Instant createdAt,
        Instant updatedAt) {
}
