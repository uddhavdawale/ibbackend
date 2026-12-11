package org.ib.ibbackend.service;

import org.ib.ibbackend.entity.Invoice;
import org.ib.ibbackend.entity.InvoiceItem;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.repository.InvoiceRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class Gstr1PreparationService {
    private static final int PAGE_SIZE = 200;
    private static final String GSTIN_PATTERN = "[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]";
    private static final Set<String> GST_STATE_CODES = Set.of(
            "01", "02", "03", "04", "05", "06", "07", "08", "09", "10",
            "11", "12", "13", "14", "15", "16", "17", "18", "19", "20",
            "21", "22", "23", "24", "25", "26", "27", "28", "29", "30",
            "31", "32", "33", "34", "35", "36", "37", "38", "97");
    private static final LocalDate B2C_THRESHOLD_CHANGE_DATE = LocalDate.of(2024, 8, 1);
    private static final LocalDate HSN_SPLIT_START_DATE = LocalDate.of(2025, 5, 1);

    private final InvoiceRepository invoiceRepository;
    private final TenantRepository tenantRepository;

    public Gstr1PreparationService(InvoiceRepository invoiceRepository, TenantRepository tenantRepository) {
        this.invoiceRepository = invoiceRepository;
        this.tenantRepository = tenantRepository;
    }

    public Map<String, Object> prepare(Long tenantId, String requestedPeriod) {
        if (tenantId == null) {
            throw new AccessDeniedException("Access denied");
        }

        PeriodRange period = parsePeriod(requestedPeriod);
        Tenant tenant = tenantRepository.findByIdForInventoryRead(tenantId)
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
        List<Invoice> invoices = loadInvoices(tenantId, period);

        List<Map<String, Object>> b2b = new ArrayList<>();
        List<Map<String, Object>> b2c = new ArrayList<>();
        List<Map<String, Object>> b2cLarge = new ArrayList<>();
        List<Map<String, Object>> unclassified = new ArrayList<>();
        Map<String, Map<String, Object>> hsnTotals = new LinkedHashMap<>();
        Map<String, Map<String, Object>> hsnB2bTotals = new LinkedHashMap<>();
        Map<String, Map<String, Object>> hsnB2cTotals = new LinkedHashMap<>();
        Map<String, Map<String, Object>> b2cOthersTotals = new LinkedHashMap<>();
        Map<String, Set<String>> b2cOthersInvoiceNumbers = new LinkedHashMap<>();
        List<Map<String, String>> issues = new ArrayList<>();
        Set<String> supplierGstins = new LinkedHashSet<>();
        BigDecimal taxableValue = BigDecimal.ZERO;
        BigDecimal cgst = BigDecimal.ZERO;
        BigDecimal sgst = BigDecimal.ZERO;
        BigDecimal igst = BigDecimal.ZERO;
        BigDecimal invoiceValue = BigDecimal.ZERO;
        int b2cOthersInvoiceCount = 0;

        for (Invoice invoice : invoices) {
            String supplierGstin = firstNonBlank(invoice.getIssuerGstin(), tenant.getGstin());
            if (supplierGstin != null) {
                supplierGstin = supplierGstin.toUpperCase(Locale.ROOT);
                supplierGstins.add(supplierGstin);
            }
            String supplierStateCode = validGstin(supplierGstin)
                    ? supplierGstin.substring(0, 2)
                    : null;
            String buyerGstin = normalizeGstin(invoice.getCustomerGstin());
            boolean buyerGstinValid = buyerGstin == null || validGstin(buyerGstin);
            if (buyerGstin != null && !buyerGstinValid) {
                addIssue(issues, "BLOCKER", "INVALID_BUYER_GSTIN",
                        "Invoice " + invoice.getInvoiceNo() + " has an invalid buyer GSTIN.");
            }
            if (!validGstin(supplierGstin)) {
                addIssue(issues, "BLOCKER", "MISSING_SUPPLIER_GSTIN",
                        "A valid supplier GSTIN is required for invoice " + invoice.getInvoiceNo() + ".");
            }
            String placeOfSupplyCode = stateCode(invoice.getPlaceOfSupplyState());
            if (placeOfSupplyCode == null) {
                addIssue(issues, "BLOCKER", "MISSING_PLACE_OF_SUPPLY",
                        "A valid place-of-supply state code is required for invoice " + invoice.getInvoiceNo() + ".");
            }
            if (invoice.getDate() == null) {
                addIssue(issues, "BLOCKER", "MISSING_INVOICE_DATE",
                        "Invoice date is missing for invoice " + invoice.getInvoiceNo() + ".");
            }
            if (invoice.getInvoiceNo() == null
                    || !invoice.getInvoiceNo().matches("[A-Za-z0-9/-]{1,16}")) {
                addIssue(issues, "BLOCKER", "INVALID_INVOICE_NUMBER",
                        "Invoice " + invoice.getInvoiceNo() + " has an invalid number; GSTR-1 allows up to 16 alphanumeric, hyphen, or slash characters.");
            }

            List<Map<String, Object>> lines = new ArrayList<>();
            BigDecimal invoiceTaxableValue = BigDecimal.ZERO;
            BigDecimal invoiceCgst = BigDecimal.ZERO;
            BigDecimal invoiceSgst = BigDecimal.ZERO;
            BigDecimal invoiceIgst = BigDecimal.ZERO;
            boolean hasMissingGstRate = false;

            List<InvoiceItem> invoiceItems = invoice.getItems() == null ? List.of() : invoice.getItems();
            if (invoiceItems.isEmpty()) {
                addIssue(issues, "BLOCKER", "MISSING_INVOICE_LINES",
                        "Invoice " + invoice.getInvoiceNo() + " has no item lines to report.");
            }
            for (InvoiceItem item : invoiceItems) {
                BigDecimal lineTaxable = valueOrZero(item.getItemSubtotal());
                BigDecimal lineCgst = valueOrZero(item.getCgst());
                BigDecimal lineSgst = valueOrZero(item.getSgst());
                BigDecimal lineIgst = valueOrZero(item.getIgst());
                BigDecimal lineTax = lineCgst.add(lineSgst).add(lineIgst);
                BigDecimal lineRate = item.getGstRate();
                String hsn = item.getHsn() == null ? "" : item.getHsn().trim();

                if (hsn.isBlank()) {
                    addIssue(issues, "BLOCKER", "MISSING_HSN",
                            "An HSN/SAC code is missing on invoice " + invoice.getInvoiceNo() + ".");
                } else {
                    addHsnLine(hsnTotals, supplierGstin, hsn, item, lineTaxable, lineCgst, lineSgst, lineIgst);
                    if (buyerGstinValid && buyerGstin != null) {
                        addHsnLine(hsnB2bTotals, supplierGstin, hsn, item, lineTaxable, lineCgst, lineSgst, lineIgst);
                    } else if (buyerGstin == null) {
                        addHsnLine(hsnB2cTotals, supplierGstin, hsn, item, lineTaxable, lineCgst, lineSgst, lineIgst);
                    }
                }
                if (lineRate == null) {
                    hasMissingGstRate = true;
                    addIssue(issues, "BLOCKER", "MISSING_GST_RATE",
                            "A GST rate is missing on invoice " + invoice.getInvoiceNo() + ".");
                }

                Map<String, Object> line = new LinkedHashMap<>();
                line.put("description", item.getName());
                line.put("hsn", hsn);
                line.put("quantity", item.getQty());
                line.put("unit", item.getUnit());
                line.put("rate", valueOrZero(lineRate));
                line.put("taxableValue", money(lineTaxable));
                line.put("cgst", money(lineCgst));
                line.put("sgst", money(lineSgst));
                line.put("igst", money(lineIgst));
                line.put("taxAmount", money(lineTax));
                lines.add(line);

                invoiceTaxableValue = invoiceTaxableValue.add(lineTaxable);
                invoiceCgst = invoiceCgst.add(lineCgst);
                invoiceSgst = invoiceSgst.add(lineSgst);
                invoiceIgst = invoiceIgst.add(lineIgst);
            }

            BigDecimal headerTaxableValue = invoice.getSubtotal() == null
                    ? invoiceTaxableValue : invoice.getSubtotal();
            BigDecimal headerInvoiceValue = invoice.getGrandTotal() == null
                    ? headerTaxableValue.add(invoiceCgst).add(invoiceSgst).add(invoiceIgst)
                    : invoice.getGrandTotal();

            String supplyType = supplierStateCode == null || placeOfSupplyCode == null
                    ? null
                    : supplierStateCode.equals(placeOfSupplyCode) ? "INTRA" : "INTER";
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("invoiceNo", invoice.getInvoiceNo());
            row.put("date", invoice.getDate());
            row.put("buyerName", invoice.getCustomerName());
            row.put("buyerGstin", buyerGstin == null ? "" : buyerGstin);
            row.put("placeOfSupply", placeOfSupplyCode == null
                    ? invoice.getPlaceOfSupplyState()
                    : placeOfSupplyCode);
            row.put("supplyType", supplyType);
            row.put("supplierGstin", supplierGstin);
            row.put("taxableValue", money(headerTaxableValue));
            row.put("cgst", money(invoiceCgst));
            row.put("sgst", money(invoiceSgst));
            row.put("igst", money(invoiceIgst));
            row.put("taxAmount", money(invoiceCgst.add(invoiceSgst).add(invoiceIgst)));
            row.put("invoiceValue", money(headerInvoiceValue));
            row.put("items", lines);

            if (buyerGstin != null && buyerGstinValid) {
                b2b.add(row);
            } else if (buyerGstin != null) {
                addUnclassified(unclassified, row,
                        "Buyer GSTIN is invalid; confirm the buyer registration before filing.");
            } else {
                b2c.add(row);
                if (supplyType == null || invoice.getDate() == null
                        || invoiceItems.isEmpty() || hasMissingGstRate) {
                    addUnclassified(unclassified, row,
                            "Supplier state, place of supply, invoice date, invoice lines, or a line tax rate is missing or invalid.");
                    addIssue(issues, "BLOCKER", "B2C_CLASSIFICATION_INCOMPLETE",
                            "B2C invoice " + invoice.getInvoiceNo()
                                    + " cannot be prepared without valid supplier state, place of supply, date, invoice lines, and line tax rates.");
                } else if ("INTER".equals(supplyType)
                        && headerInvoiceValue.compareTo(b2cLargeThreshold(invoice.getDate())) > 0) {
                    b2cLarge.add(row);
                } else {
                    b2cOthersInvoiceCount++;
                    for (InvoiceItem item : invoiceItems) {
                        if (item.getGstRate() != null) {
                            addB2cOthersLine(
                                    b2cOthersTotals,
                                    b2cOthersInvoiceNumbers,
                                    supplierGstin,
                                    placeOfSupplyCode,
                                    supplyType,
                                    item.getGstRate(),
                                    invoice.getInvoiceNo(),
                                    valueOrZero(item.getItemSubtotal()),
                                    valueOrZero(item.getCgst()),
                                    valueOrZero(item.getSgst()),
                                    valueOrZero(item.getIgst()));
                        }
                    }
                }
            }

            taxableValue = taxableValue.add(headerTaxableValue);
            cgst = cgst.add(invoiceCgst);
            sgst = sgst.add(invoiceSgst);
            igst = igst.add(invoiceIgst);
            invoiceValue = invoiceValue.add(headerInvoiceValue);
        }

        if (invoices.isEmpty() && tenant.getGstin() != null && !tenant.getGstin().isBlank()) {
            supplierGstins.add(tenant.getGstin().trim().toUpperCase(Locale.ROOT));
        }
        if (supplierGstins.isEmpty()) {
            addIssue(issues, "BLOCKER", "MISSING_SUPPLIER_GSTIN",
                    "Add a valid GSTIN to the store or invoice issuer profile before preparing this return.");
        } else if (supplierGstins.size() > 1) {
            addIssue(issues, "BLOCKER", "MULTIPLE_SUPPLIER_GSTINS",
                    "This period contains invoices issued under multiple GSTINs. Prepare a separate return for each registration.");
        }
        if (!b2c.isEmpty()) {
            addIssue(issues, "REVIEW", "BUYER_CLASSIFICATION_REVIEW",
                    b2c.size() + " invoice(s) have no buyer GSTIN snapshot and are grouped as B2C. Confirm the buyers are unregistered.");
        }
        if (!b2b.isEmpty()) {
            addIssue(issues, "REVIEW", "BUYER_REGISTRATION_REVIEW",
                    "Confirm each B2B buyer GSTIN was active on its invoice date; this application checks the GSTIN format but does not verify registration status with GSTN.");
        }
        if (invoices.isEmpty()) {
            addIssue(issues, "INFO", "NO_INVOICES", "No active GST invoices were found for this period.");
        }

        for (Map.Entry<String, Map<String, Object>> entry : b2cOthersTotals.entrySet()) {
            Set<String> invoiceNumbers = b2cOthersInvoiceNumbers.get(entry.getKey());
            entry.getValue().put("invoiceCount", invoiceNumbers == null ? 0 : invoiceNumbers.size());
        }

        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("taxableValue", money(taxableValue));
        totals.put("cgst", money(cgst));
        totals.put("sgst", money(sgst));
        totals.put("igst", money(igst));
        totals.put("totalTax", money(cgst.add(sgst).add(igst)));
        totals.put("invoiceValue", money(invoiceValue));

        Map<String, Object> report = new LinkedHashMap<>();
        report.put("period", period.key());
        report.put("fromDate", period.from().toString());
        report.put("toDate", period.to().toString());
        report.put("supplierGstins", List.copyOf(supplierGstins));
        report.put("invoiceCount", invoices.size());
        report.put("b2bInvoiceCount", b2b.size());
        report.put("b2cInvoiceCount", b2c.size());
        report.put("b2cLargeInvoiceCount", b2cLarge.size());
        report.put("b2cOthersInvoiceCount", b2cOthersInvoiceCount);
        report.put("unclassifiedInvoiceCount", unclassified.size());
        report.put("b2cLargeThresholdNote", "Interstate B2C invoices above ₹2,50,000 through July 2024, or above ₹1,00,000 from August 2024, are reported invoice-wise as B2C Large.");
        report.put("totals", totals);
        report.put("b2bInvoices", b2b);
        report.put("b2cInvoices", b2c);
        report.put("b2cLargeInvoices", b2cLarge);
        report.put("b2cOthersSummary", new ArrayList<>(b2cOthersTotals.values()));
        report.put("unclassifiedInvoices", unclassified);
        report.put("hsnSummary", new ArrayList<>(hsnTotals.values()));
        report.put("hsnB2bSummary", new ArrayList<>(hsnB2bTotals.values()));
        report.put("hsnB2cSummary", new ArrayList<>(hsnB2cTotals.values()));
        report.put("hsnSummarySplitBySupplyType", !period.to().isBefore(LocalDate.of(2025, 5, 1)));
        report.put("issues", issues);
        report.put("readyForReview", issues.stream().noneMatch(issue -> "BLOCKER".equals(issue.get("severity"))));
        report.put("coverageNote", "Standard domestic B2B and B2C supplies are grouped into B2B, B2C Large, and consolidated B2C Others. The downloadable working paper includes blank entry templates for other GSTR-1 sections, but those details are not captured or verified by this application. Complete all applicable templates, confirm GST UQC/cess and special supply flags, and reconcile on the GST Portal. This workbook is not an official GSTN upload file.");
        return report;
    }

    private List<Invoice> loadInvoices(Long tenantId, PeriodRange period) {
        Pageable pageable = PageRequest.of(0, PAGE_SIZE,
                Sort.by(Sort.Direction.ASC, "date").and(Sort.by(Sort.Direction.ASC, "id")));
        List<Invoice> invoices = new ArrayList<>();
        Page<Invoice> invoicePage;
        do {
            invoicePage = invoiceRepository.findForGstr1ByTenantIdAndDateRange(
                    tenantId,
                    period.from(),
                    period.to(),
                    Invoice.InvoiceStatus.CANCELLED,
                    pageable);
            invoices.addAll(invoicePage.getContent());
            pageable = invoicePage.hasNext() ? invoicePage.nextPageable() : pageable;
        } while (invoicePage.hasNext());
        return invoices;
    }

    private void addHsnLine(
            Map<String, Map<String, Object>> totals,
            String supplierGstin,
            String hsn,
            InvoiceItem item,
            BigDecimal taxable,
            BigDecimal cgst,
            BigDecimal sgst,
            BigDecimal igst
    ) {
        BigDecimal rate = valueOrZero(item.getGstRate());
        String unit = item.getUnit() == null ? "" : item.getUnit();
        String key = supplierGstin + "|" + hsn + "|" + rate.stripTrailingZeros().toPlainString() + "|" + unit;
        Map<String, Object> summary = totals.computeIfAbsent(key, ignored -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("supplierGstin", supplierGstin);
            row.put("hsn", hsn);
            row.put("description", item.getName());
            row.put("unit", unit);
            row.put("rate", rate);
            row.put("quantity", 0);
            row.put("taxableValue", BigDecimal.ZERO);
            row.put("cgst", BigDecimal.ZERO);
            row.put("sgst", BigDecimal.ZERO);
            row.put("igst", BigDecimal.ZERO);
            return row;
        });
        summary.put("quantity", ((Number) summary.get("quantity")).intValue()
                + (item.getQty() == null ? 0 : item.getQty()));
        summary.put("taxableValue", ((BigDecimal) summary.get("taxableValue")).add(taxable));
        summary.put("cgst", ((BigDecimal) summary.get("cgst")).add(cgst));
        summary.put("sgst", ((BigDecimal) summary.get("sgst")).add(sgst));
        summary.put("igst", ((BigDecimal) summary.get("igst")).add(igst));
    }

    private void addB2cOthersLine(
            Map<String, Map<String, Object>> totals,
            Map<String, Set<String>> invoiceNumbers,
            String supplierGstin,
            String placeOfSupply,
            String supplyType,
            BigDecimal rate,
            String invoiceNo,
            BigDecimal taxable,
            BigDecimal cgst,
            BigDecimal sgst,
            BigDecimal igst
    ) {
        String key = supplierGstin + "|" + placeOfSupply + "|" + rate.stripTrailingZeros().toPlainString();
        Map<String, Object> summary = totals.computeIfAbsent(key, ignored -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("supplierGstin", supplierGstin);
            row.put("placeOfSupply", placeOfSupply);
            row.put("supplyType", supplyType);
            row.put("rate", rate);
            row.put("taxableValue", BigDecimal.ZERO);
            row.put("cgst", BigDecimal.ZERO);
            row.put("sgst", BigDecimal.ZERO);
            row.put("igst", BigDecimal.ZERO);
            row.put("totalTax", BigDecimal.ZERO);
            return row;
        });
        BigDecimal tax = cgst.add(sgst).add(igst);
        summary.put("taxableValue", ((BigDecimal) summary.get("taxableValue")).add(taxable));
        summary.put("cgst", ((BigDecimal) summary.get("cgst")).add(cgst));
        summary.put("sgst", ((BigDecimal) summary.get("sgst")).add(sgst));
        summary.put("igst", ((BigDecimal) summary.get("igst")).add(igst));
        summary.put("totalTax", ((BigDecimal) summary.get("totalTax")).add(tax));
        invoiceNumbers.computeIfAbsent(key, ignored -> new LinkedHashSet<>())
                .add(invoiceNo == null ? "" : invoiceNo);
    }

    private void addUnclassified(
            List<Map<String, Object>> unclassified,
            Map<String, Object> invoice,
            String reason
    ) {
        Map<String, Object> row = new LinkedHashMap<>(invoice);
        row.put("classificationIssue", reason);
        unclassified.add(row);
    }

    private BigDecimal b2cLargeThreshold(LocalDate invoiceDate) {
        return invoiceDate.isBefore(B2C_THRESHOLD_CHANGE_DATE)
                ? new BigDecimal("250000")
                : new BigDecimal("100000");
    }

    private boolean validGstin(String gstin) {
        return gstin != null && gstin.toUpperCase(Locale.ROOT).matches(GSTIN_PATTERN);
    }

    private String stateCode(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String code = value.trim();
        if (code.matches("[0-9]")) {
            code = "0" + code;
        }
        return GST_STATE_CODES.contains(code) ? code : null;
    }

    private PeriodRange parsePeriod(String value) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A GSTR-1 period is required.");
        }
        try {
            if (value.matches("\\d{4}-\\d{2}")) {
                YearMonth month = YearMonth.parse(value);
                return new PeriodRange(value, month.atDay(1), month.atEndOfMonth());
            }
            if (value.matches("\\d{4}-Q[1-4]")) {
                int year = Integer.parseInt(value.substring(0, 4));
                int firstMonth = (Integer.parseInt(value.substring(6)) - 1) * 3 + 1;
                YearMonth quarterStart = YearMonth.of(year, firstMonth);
                return new PeriodRange(value, quarterStart.atDay(1), quarterStart.plusMonths(2).atEndOfMonth());
            }
        } catch (DateTimeParseException | NumberFormatException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The GSTR-1 period is invalid.");
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a period in YYYY-MM or YYYY-Q1 format.");
    }

    private void addIssue(List<Map<String, String>> issues, String severity, String code, String message) {
        if (issues.stream().noneMatch(issue -> code.equals(issue.get("code")) && message.equals(issue.get("message")))) {
            issues.add(Map.of("severity", severity, "code", code, "message", message));
        }
    }

    private String normalizeGstin(String gstin) {
        if (gstin == null || gstin.isBlank()) {
            return null;
        }
        return gstin.trim().toUpperCase(Locale.ROOT);
    }

    private String firstNonBlank(String preferred, String fallback) {
        return preferred == null || preferred.isBlank() ? fallback : preferred.trim();
    }

    private BigDecimal valueOrZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private record PeriodRange(String key, LocalDate from, LocalDate to) {
    }
}
