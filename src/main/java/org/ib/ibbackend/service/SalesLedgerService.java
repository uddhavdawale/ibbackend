package org.ib.ibbackend.service;

import org.ib.ibbackend.dto.SalesLedgerResponse;
import org.ib.ibbackend.dto.SalesLedgerRow;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.SalesLedgerRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

@Service
public class SalesLedgerService {
    public static final int DEFAULT_PAGE_SIZE = 25;
    public static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_SEARCH_LENGTH = 200;
    private static final List<String> BILL_TYPES = List.of("GST", "NON_GST");
    private static final List<String> PAYMENT_STATUSES = List.of("PENDING", "PARTIAL", "PAID", "CANCELLED");

    private final SalesLedgerRepository repository;

    public SalesLedgerService(SalesLedgerRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SalesLedgerResponse getLedger(
            int page, int requestedSize, String search, String billType, String paymentStatus,
            LocalDate from, LocalDate to) {
        Integer tenantId = requireTenantId();
        int size = normalizePageSize(requestedSize);
        validateRequest(page, search, from, to);
        String normalizedBillType = normalizeOption(billType, BILL_TYPES, "billType");
        String normalizedPaymentStatus = normalizeOption(paymentStatus, PAYMENT_STATUSES, "paymentStatus");
        String normalizedSearch = normalize(search);
        long offset = (long) page * size;

        List<SalesLedgerRow> rows = repository.findPage(
                tenantId, normalizedSearch, normalizedBillType, normalizedPaymentStatus, from, to, offset, size);
        SalesLedgerResponse.Summary summary = repository.summarize(
                tenantId, normalizedSearch, normalizedBillType, normalizedPaymentStatus, from, to);
        long totalElements = summary.invoiceCount();
        int totalPages = totalElements == 0
                ? 0
                : (int) Math.min(Integer.MAX_VALUE, ((totalElements - 1) / size) + 1);
        return new SalesLedgerResponse(
                rows,
                new SalesLedgerResponse.PageMetadata(page, size, totalElements, totalPages),
                summary);
    }

    private Integer requireTenantId() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new AccessDeniedException("Access denied");
        }
        try {
            return Math.toIntExact(tenantId);
        } catch (ArithmeticException exception) {
            throw new AccessDeniedException("Access denied");
        }
    }

    private int normalizePageSize(int requestedSize) {
        if (requestedSize <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(requestedSize, MAX_PAGE_SIZE);
    }

    private void validateRequest(int page, String search, LocalDate from, LocalDate to) {
        if (page < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page must be non-negative");
        }
        if (search != null && search.length() > MAX_SEARCH_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search is too long");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "From date must not be after to date");
        }
    }

    private String normalizeOption(String value, List<String> allowed, String parameterName) {
        String normalized = normalize(value);
        if (normalized == null) {
            return null;
        }
        normalized = normalized.toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid " + parameterName);
        }
        return normalized;
    }

    private String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
