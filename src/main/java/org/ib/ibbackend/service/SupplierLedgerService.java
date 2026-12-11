package org.ib.ibbackend.service;

import org.ib.ibbackend.dto.SupplierLedgerResponse;
import org.ib.ibbackend.dto.SupplierLedgerRow;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.entity.StoreType;
import org.ib.ibbackend.repository.SupplierLedgerRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

@Service
public class SupplierLedgerService {
    public static final int DEFAULT_PAGE_SIZE = 25;
    public static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_SEARCH_LENGTH = 200;
    private static final int MAX_SUPPLIER_KEY_LENGTH = 128;
    private static final String CSV_HEADER = "id,supplierKey,supplierType,supplierId,supplierName,entryType,"
            + "transactionDate,balanceDelta,description,sourceType,sourceId,openingBalance,closingBalance";

    private final SupplierLedgerRepository repository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;

    public SupplierLedgerService(
            SupplierLedgerRepository repository,
            TenantRepository tenantRepository,
            UserRepository userRepository) {
        this.repository = repository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public SupplierLedgerResponse getLedger(
            int page, int requestedSize, String search, String supplierKey, LocalDate from, LocalDate to) {
        AccessScope scope = requireAuthorizedScope();
        int size = normalizePageSize(requestedSize);
        validateRequest(page, size, search, supplierKey, from, to);
        long offset = (long) page * size;
        String normalizedSearch = normalize(search);
        String normalizedSupplierKey = normalize(supplierKey);
        long totalElements = repository.countMatching(
                scope.tenantId(), scope.includeRetail(), scope.includePharmacy(),
                normalizedSearch, normalizedSupplierKey, from, to);
        List<SupplierLedgerRow> rows = repository.findPage(
                scope.tenantId(), scope.includeRetail(), scope.includePharmacy(),
                normalizedSearch, normalizedSupplierKey, from, to, offset, size);
        SupplierLedgerResponse.Summary summary = repository.summarize(
                scope.tenantId(), scope.includeRetail(), scope.includePharmacy(),
                normalizedSearch, normalizedSupplierKey, from, to);
        List<org.ib.ibbackend.dto.SupplierLedgerOption> options = page == 0
                ? repository.findSupplierOptions(scope.tenantId(), scope.includeRetail(), scope.includePharmacy())
                : List.of();
        int totalPages = totalElements == 0
                ? 0
                : (int) Math.min(Integer.MAX_VALUE, ((totalElements - 1) / size) + 1);
        return new SupplierLedgerResponse(
                rows,
                new SupplierLedgerResponse.PageMetadata(page, size, totalElements, totalPages),
                summary,
                options);
    }

    public AccessScope requireAuthorizedScope() {
        Long tenantContextId = TenantContext.getCurrentTenant();
        if (tenantContextId == null) {
            throw new AccessDeniedException("Access denied");
        }

        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantContextId)
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
        StoreType storeType = tenant.getStoreType();
        boolean includeRetail = storeType == StoreType.RETAIL;
        boolean includePharmacy = storeType != null && storeType.usesPharmacyInventory();
        if (!includeRetail && !includePharmacy) {
            throw new AccessDeniedException("Access denied");
        }

        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null) {
            throw new AccessDeniedException("Access denied");
        }
        User user = userRepository.findByEmail(authentication.getName())
                .or(() -> userRepository.findByUsername(authentication.getName()))
                .filter(candidate -> candidate.getTenant() != null
                        && tenantContextId.longValue() == candidate.getTenant().getId()
                        && !candidate.isDisabled()
                        && !UserRolePolicy.isDisabledRole(candidate.getRole()))
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
        if (!UserRolePolicy.canManageBilling(user.getRole())
                && !UserRolePolicy.canManagePharmacyInventory(user.getRole())) {
            throw new AccessDeniedException("Access denied");
        }

        final int tenantId;
        try {
            tenantId = Math.toIntExact(tenantContextId);
        } catch (ArithmeticException exception) {
            throw new AccessDeniedException("Access denied");
        }
        return new AccessScope(tenantId, includeRetail, includePharmacy);
    }

    @Transactional(readOnly = true)
    public void writeCsv(
            AccessScope scope, String search, String supplierKey, LocalDate from, LocalDate to, OutputStream output)
            throws IOException {
        validateRequest(0, DEFAULT_PAGE_SIZE, search, supplierKey, from, to);
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(output, StandardCharsets.UTF_8));
        writer.write(CSV_HEADER);
        writer.newLine();
        repository.streamMatchingRows(
                scope.tenantId(), scope.includeRetail(), scope.includePharmacy(),
                normalize(search), normalize(supplierKey), from, to, row -> {
                    try {
                        writeCsvRow(writer, row);
                    } catch (IOException exception) {
                        throw new CsvWriteException(exception);
                    }
                });
        writer.flush();
    }

    private void validateRequest(
            int page, int size, String search, String supplierKey, LocalDate from, LocalDate to) {
        if (page < 0 || size < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page must be non-negative and size positive");
        }
        if ((long) page * size > Long.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page is too large");
        }
        if (search != null && search.length() > MAX_SEARCH_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search is too long");
        }
        if (supplierKey != null && supplierKey.length() > MAX_SUPPLIER_KEY_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Supplier key is too long");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "From date must not be after to date");
        }
    }

    private int normalizePageSize(int requestedSize) {
        if (requestedSize <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(requestedSize, MAX_PAGE_SIZE);
    }

    private String normalize(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private void writeCsvRow(BufferedWriter writer, SupplierLedgerRow row) throws IOException {
        writeCsvCells(writer, List.of(
                safeText(row.id()),
                safeText(row.supplierKey()),
                safeText(row.supplierType()),
                safeText(row.supplierId()),
                safeText(row.supplierName()),
                safeText(row.entryType()),
                safeText(row.transactionDate()),
                decimal(row.balanceDelta()),
                safeText(row.description()),
                safeText(row.sourceType()),
                safeText(row.sourceId()),
                decimal(row.openingBalance()),
                decimal(row.closingBalance())));
    }

    private void writeCsvCells(BufferedWriter writer, List<String> cells) throws IOException {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                writer.write(',');
            }
            writer.write('"');
            writer.write(cells.get(i).replace("\"", "\"\""));
            writer.write('"');
        }
        writer.newLine();
    }

    private String safeText(Object value) {
        if (value == null) {
            return "";
        }
        String text = value.toString();
        String normalized = text.stripLeading();
        if (!normalized.isEmpty() && "=+-@".indexOf(normalized.charAt(0)) >= 0) {
            return "'" + text;
        }
        return text;
    }

    private String decimal(BigDecimal value) {
        return value == null ? "0" : value.toPlainString();
    }

    public record AccessScope(Integer tenantId, boolean includeRetail, boolean includePharmacy) {
    }

    public static class CsvWriteException extends RuntimeException {
        public CsvWriteException(IOException cause) {
            super(cause);
        }
    }
}
