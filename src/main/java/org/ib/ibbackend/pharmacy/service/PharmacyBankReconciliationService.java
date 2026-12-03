package org.ib.ibbackend.pharmacy.service;

import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.dto.PharmacyBankStatementIgnoreRequest;
import org.ib.ibbackend.pharmacy.dto.PharmacyBankStatementImportRequest;
import org.ib.ibbackend.pharmacy.entity.*;
import org.ib.ibbackend.pharmacy.repository.*;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class PharmacyBankReconciliationService {
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_PERIOD_DAYS = 366;

    private final PharmacyBankStatementRepository statementRepository;
    private final PharmacyBankStatementLineRepository lineRepository;
    private final PharmacySupplierPaymentRepository paymentRepository;
    private final TenantRepository tenantRepository;
    private final UserRepository userRepository;

    public PharmacyBankReconciliationService(PharmacyBankStatementRepository statementRepository,
                                             PharmacyBankStatementLineRepository lineRepository,
                                             PharmacySupplierPaymentRepository paymentRepository,
                                             TenantRepository tenantRepository,
                                             UserRepository userRepository) {
        this.statementRepository = statementRepository;
        this.lineRepository = lineRepository;
        this.paymentRepository = paymentRepository;
        this.tenantRepository = tenantRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public Map<String, Object> importStatement(PharmacyBankStatementImportRequest request,
                                                String idempotencyKey) {
        RequestContext context = requireWriterContext();
        String key = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (key.isEmpty() || key.length() > 120) {
            throw badRequest("Idempotency-Key is required and must be at most 120 characters");
        }
        if (request.periodStart().isAfter(request.periodEnd())
                || ChronoUnit.DAYS.between(request.periodStart(), request.periodEnd()) > MAX_PERIOD_DAYS) {
            throw badRequest("Statement period must be valid and no longer than 366 days");
        }
        for (PharmacyBankStatementImportRequest.Entry entry : request.entries()) {
            if (entry.transactionDate().isBefore(request.periodStart())
                    || entry.transactionDate().isAfter(request.periodEnd())) {
                throw badRequest("Every transaction date must be within the statement period");
            }
            if (entry.amount().stripTrailingZeros().scale() > 2) {
                throw badRequest("Statement amounts may have no more than two decimal places");
            }
        }

        String requestHash = hashRequest(request);
        var existing = statementRepository.findByTenantIdAndIdempotencyKey(context.tenantId(), key);
        if (existing.isPresent()) {
            PharmacyBankStatement statement = existing.get();
            if (!statement.getRequestHash().equals(requestHash)) {
                throw conflict("Idempotency-Key was already used with a different statement");
            }
            return statementView(statement, true);
        }

        PharmacyBankStatement statement = new PharmacyBankStatement();
        statement.setTenant(context.tenant());
        statement.setCreatedBy(context.user());
        statement.setStatementReference(trimToNull(request.statementReference()));
        statement.setPeriodStart(request.periodStart());
        statement.setPeriodEnd(request.periodEnd());
        statement.setIdempotencyKey(key);
        statement.setRequestHash(requestHash);
        statement = statementRepository.saveAndFlush(statement);

        int lineNumber = 1;
        for (PharmacyBankStatementImportRequest.Entry entry : request.entries()) {
            PharmacyBankStatementLine line = new PharmacyBankStatementLine();
            line.setStatement(statement);
            line.setTenantId(Math.toIntExact(context.tenantId()));
            line.setLineNumber(lineNumber++);
            line.setTransactionDate(entry.transactionDate());
            line.setAmount(entry.amount().setScale(2, java.math.RoundingMode.UNNECESSARY));
            line.setDirection(entry.direction().name());
            line.setExternalReference(trimToNull(entry.externalReference()));
            lineRepository.save(line);
        }
        return statementView(statement, false);
    }

    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listStatements(int page, int size) {
        Long tenantId = requireWriterContext().tenantId();
        Pageable pageable = PageRequest.of(Math.max(0, page), safePageSize(size),
                Sort.by("createdAt").descending());
        return statementRepository.findByTenantId(tenantId, pageable)
                .map(statement -> statementView(statement, false));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getStatement(Long statementId) {
        Long tenantId = requireWriterContext().tenantId();
        PharmacyBankStatement statement = findStatement(statementId, tenantId);
        Map<String, Object> view = statementView(statement, false);
        view.put("entries", lineRepository.findByStatementIdOrderByLineNumber(statementId)
                .stream().map(this::lineView).toList());
        return view;
    }

    @Transactional
    public Map<String, Object> matchPayment(Long statementId, Long lineId, Long paymentId) {
        RequestContext context = requireWriterContext();
        PharmacyBankStatement statement = statementRepository
                .findByIdAndTenantIdForUpdate(statementId, context.tenantId())
                .orElseThrow(() -> notFound("Statement not found"));
        ensureOpen(statement);
        PharmacyBankStatementLine line = lineRepository
                .findByIdAndStatementAndTenantForUpdate(lineId, statementId, context.tenantId())
                .orElseThrow(() -> notFound("Statement line not found"));
        if (line.getStatus() == PharmacyBankStatementLine.Status.MATCHED
                && line.getSupplierPayment() != null
                && line.getSupplierPayment().getId().equals(paymentId)) {
            return lineView(line);
        }
        ensureUnreviewed(line);
        if (!"DEBIT".equals(line.getDirection())) {
            throw badRequest("Only debit statement lines can be matched to supplier payments");
        }
        PharmacySupplierPayment payment = paymentRepository
                .findByIdAndTenantIdForUpdate(paymentId, context.tenantId())
                .orElseThrow(() -> notFound("Supplier payment not found"));
        if (line.getAmount().compareTo(payment.getAmount()) != 0) {
            throw conflict("Statement and supplier payment amounts must match exactly");
        }
        line.setSupplierPayment(payment);
        line.setStatus(PharmacyBankStatementLine.Status.MATCHED);
        line.setReviewedBy(context.user());
        line.setReviewedAt(Instant.now());
        return lineView(lineRepository.saveAndFlush(line));
    }

    @Transactional
    public Map<String, Object> ignoreLine(Long statementId, Long lineId,
                                          PharmacyBankStatementIgnoreRequest request) {
        RequestContext context = requireWriterContext();
        PharmacyBankStatement statement = statementRepository
                .findByIdAndTenantIdForUpdate(statementId, context.tenantId())
                .orElseThrow(() -> notFound("Statement not found"));
        ensureOpen(statement);
        PharmacyBankStatementLine line = lineRepository
                .findByIdAndStatementAndTenantForUpdate(lineId, statementId, context.tenantId())
                .orElseThrow(() -> notFound("Statement line not found"));
        ensureUnreviewed(line);
        line.setStatus(PharmacyBankStatementLine.Status.IGNORED);
        line.setReviewNote(request.reason().trim());
        line.setReviewedBy(context.user());
        line.setReviewedAt(Instant.now());
        return lineView(lineRepository.saveAndFlush(line));
    }

    @Transactional
    public Map<String, Object> completeStatement(Long statementId) {
        Long tenantId = requireWriterContext().tenantId();
        PharmacyBankStatement statement = statementRepository
                .findByIdAndTenantIdForUpdate(statementId, tenantId)
                .orElseThrow(() -> notFound("Statement not found"));
        ensureOpen(statement);
        if (lineRepository.countByStatementIdAndStatus(
                statementId, PharmacyBankStatementLine.Status.UNMATCHED) > 0) {
            throw conflict("Review every statement line as matched or ignored before completing");
        }
        statement.setStatus(PharmacyBankStatement.Status.RECONCILED);
        statement.setReconciledAt(Instant.now());
        return statementView(statementRepository.saveAndFlush(statement), false);
    }

    private RequestContext requireWriterContext() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"));
        if (tenant.getStoreType() == null || !tenant.getStoreType().usesPharmacyInventory()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pharmacy inventory is not enabled");
        }
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        String principal = authentication == null ? null : authentication.getName();
        User user = principal == null ? null : userRepository.findByEmail(principal)
                .or(() -> userRepository.findByUsername(principal)).orElse(null);
        if (user == null || user.getTenant() == null || !tenantId.equals((long) user.getTenant().getId())
                || user.isDisabled() || UserRolePolicy.isDisabledRole(user.getRole())
                || !UserRolePolicy.canManagePharmacyInventory(user.getRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only store admins, store managers, or inventory managers can reconcile statements");
        }
        return new RequestContext(tenantId, tenant, user);
    }

    private PharmacyBankStatement findStatement(Long statementId, Long tenantId) {
        return statementRepository.findByIdAndTenantId(statementId, tenantId)
                .orElseThrow(() -> notFound("Statement not found"));
    }

    private void ensureOpen(PharmacyBankStatement statement) {
        if (statement.getStatus() != PharmacyBankStatement.Status.OPEN) {
            throw conflict("Reconciled statements are read-only");
        }
    }

    private void ensureUnreviewed(PharmacyBankStatementLine line) {
        if (line.getStatus() != PharmacyBankStatementLine.Status.UNMATCHED) {
            throw conflict("Statement line has already been reviewed");
        }
    }

    private Map<String, Object> statementView(PharmacyBankStatement statement, boolean replayed) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", statement.getId());
        view.put("statementReference", statement.getStatementReference());
        view.put("periodStart", statement.getPeriodStart());
        view.put("periodEnd", statement.getPeriodEnd());
        view.put("status", statement.getStatus());
        view.put("createdAt", statement.getCreatedAt());
        view.put("reconciledAt", statement.getReconciledAt());
        view.put("idempotentReplay", replayed);
        return view;
    }

    private Map<String, Object> lineView(PharmacyBankStatementLine line) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", line.getId());
        view.put("lineNumber", line.getLineNumber());
        view.put("transactionDate", line.getTransactionDate());
        view.put("amount", line.getAmount());
        view.put("direction", line.getDirection());
        view.put("externalReference", line.getExternalReference());
        view.put("status", line.getStatus());
        view.put("supplierPaymentId", line.getSupplierPayment() == null
                ? null : line.getSupplierPayment().getId());
        view.put("reviewNote", line.getReviewNote());
        view.put("reviewedAt", line.getReviewedAt());
        return view;
    }

    private String hashRequest(PharmacyBankStatementImportRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(request.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) return null;
        return value.trim();
    }

    private int safePageSize(int size) {
        return size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    private record RequestContext(Long tenantId, Tenant tenant, User user) { }
}
