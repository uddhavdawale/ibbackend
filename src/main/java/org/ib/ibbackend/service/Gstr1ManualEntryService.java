package org.ib.ibbackend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.ib.ibbackend.dto.Gstr1ManualEntryRequest;
import org.ib.ibbackend.dto.Gstr1ManualEntryResponse;
import org.ib.ibbackend.entity.Gstr1ManualEntry;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.Gstr1ManualEntryRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class Gstr1ManualEntryService {
    private static final int MAX_VALUE_LENGTH = 2_000;
    private static final int MAX_ENTRY_JSON_LENGTH = 12_000;
    private static final String GSTIN_PATTERN = "[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]";
    private static final Set<String> GST_STATE_CODES = Set.of(
            "01", "02", "03", "04", "05", "06", "07", "08", "09", "10",
            "11", "12", "13", "14", "15", "16", "17", "18", "19", "20",
            "21", "22", "23", "24", "25", "26", "27", "28", "29", "30",
            "31", "32", "33", "34", "35", "36", "37", "38", "97");
    private static final TypeReference<LinkedHashMap<String, String>> ENTRY_MAP_TYPE = new TypeReference<>() {
    };

    private static final Map<String, SectionDefinition> SECTIONS = Map.ofEntries(
            Map.entry("b2b_flags", section(
                    "Invoice_No", "Supplier_GSTIN", "Recipient_GSTIN", "Portal_Table", "Reverse_Charge",
                    "SEZ_Supply_Type", "Deemed_Export", "UIN", "Differential_Rate_Eligibility", "Tax_Rate", "GST_UQC", "Cess", "Notes",
                    "Invoice_No", "Supplier_GSTIN", "Recipient_GSTIN", "Portal_Table", "Tax_Rate")),
            Map.entry("b2cl_flags", section(
                    "Invoice_No", "Supplier_GSTIN", "Place_of_Supply", "Differential_Rate_Eligibility", "Tax_Rate", "GST_UQC", "Cess", "Notes",
                    "Invoice_No", "Supplier_GSTIN", "Place_of_Supply", "Differential_Rate_Eligibility", "Tax_Rate")),
            Map.entry("b2cs_cess", section(
                    "Place_of_Supply", "Tax_Rate", "Cess", "Notes",
                    "Place_of_Supply", "Tax_Rate", "Cess")),
            Map.entry("exports", section(
                    "Supplier_GSTIN", "Invoice_No", "Invoice_Date", "Port_Code", "Shipping_Bill_No", "Shipping_Bill_Date",
                    "Invoice_Value", "GST_Payment_Option", "Tax_Rate", "Taxable_Value", "IGST", "Cess", "Notes",
                    "Supplier_GSTIN", "Invoice_No", "Invoice_Date", "Invoice_Value", "GST_Payment_Option", "Tax_Rate", "Taxable_Value")),
            Map.entry("sez_supplies", section(
                    "Supplier_GSTIN", "Recipient_GSTIN", "Invoice_No", "Invoice_Date", "Invoice_Value", "Place_of_Supply",
                    "SEZ_Payment_Status", "Tax_Rate", "Taxable_Value", "CGST", "SGST", "IGST", "Cess", "Notes",
                    "Supplier_GSTIN", "Recipient_GSTIN", "Invoice_No", "Invoice_Date", "Invoice_Value", "SEZ_Payment_Status", "Tax_Rate", "Taxable_Value")),
            Map.entry("deemed_exports", section(
                    "Supplier_GSTIN", "Recipient_GSTIN", "Invoice_No", "Invoice_Date", "Invoice_Value", "Place_of_Supply",
                    "Tax_Rate", "Taxable_Value", "CGST", "SGST", "IGST", "Cess", "Notes",
                    "Supplier_GSTIN", "Recipient_GSTIN", "Invoice_No", "Invoice_Date", "Invoice_Value", "Tax_Rate", "Taxable_Value")),
            Map.entry("nil_exempt_non_gst", section(
                    "Supply_Type", "Recipient_Type", "Nil_Rated_Value", "Exempt_Value", "Non_GST_Value", "Notes",
                    "Supply_Type", "Recipient_Type")),
            Map.entry("cdnr_registered", section(
                    "Supplier_GSTIN", "Recipient_GSTIN", "Recipient_Name", "Note_No", "Note_Date", "Note_Type",
                    "Original_Invoice_No", "Original_Invoice_Date", "Note_Value", "Place_of_Supply", "Reverse_Charge",
                    "SEZ_or_Deemed_Export", "Tax_Rate", "Taxable_Value", "CGST", "SGST", "IGST", "Cess", "Notes",
                    "Supplier_GSTIN", "Recipient_GSTIN", "Note_No", "Note_Date", "Note_Type", "Note_Value", "Tax_Rate", "Taxable_Value")),
            Map.entry("cdnur_unregistered", section(
                    "Supplier_GSTIN", "Recipient_Type", "Note_No", "Note_Date", "Note_Type", "Original_Invoice_No",
                    "Original_Invoice_Date", "Note_Value", "Place_of_Supply", "Tax_Rate", "Taxable_Value", "IGST", "Cess", "Notes",
                    "Supplier_GSTIN", "Recipient_Type", "Note_No", "Note_Date", "Note_Type", "Note_Value", "Tax_Rate", "Taxable_Value")),
            Map.entry("advances_received", section(
                    "Place_of_Supply", "Supply_Type", "Tax_Rate", "Gross_Advance_Received", "CGST", "SGST", "IGST", "Cess", "Notes",
                    "Place_of_Supply", "Supply_Type", "Tax_Rate", "Gross_Advance_Received")),
            Map.entry("advance_adjustment", section(
                    "Place_of_Supply", "Supply_Type", "Tax_Rate", "Gross_Advance_Adjusted_Excluding_Tax",
                    "CGST", "SGST", "IGST", "Cess", "Notes",
                    "Place_of_Supply", "Supply_Type", "Tax_Rate", "Gross_Advance_Adjusted_Excluding_Tax")),
            Map.entry("hsn_summary", section(
                    "Supply_Category", "HSN_SAC", "Description", "GST_UQC", "Quantity", "Tax_Rate",
                    "Taxable_Value", "CGST", "SGST", "IGST", "Cess", "Notes",
                    "Supply_Category", "HSN_SAC", "GST_UQC", "Quantity", "Tax_Rate", "Taxable_Value")),
            Map.entry("documents_issued", section(
                    "Document_Type", "Series_From", "Series_To", "Total_Documents", "Cancelled_Documents", "Net_Issued_Documents", "Notes",
                    "Document_Type", "Series_From", "Series_To", "Total_Documents", "Cancelled_Documents", "Net_Issued_Documents")),
            Map.entry("eco_tcs", section(
                    "ECO_GSTIN", "Net_Taxable_Supplies", "CGST", "SGST", "IGST", "Cess", "Notes",
                    "ECO_GSTIN", "Net_Taxable_Supplies")),
            Map.entry("eco_9_5", section(
                    "ECO_GSTIN", "Net_Taxable_Supplies", "CGST", "SGST", "IGST", "Cess", "Notes",
                    "ECO_GSTIN", "Net_Taxable_Supplies")),
            Map.entry("section_9_5", section(
                    "Supply_Category", "Supplier_GSTIN", "Recipient_GSTIN", "Document_No", "Document_Date", "Total_Value",
                    "Place_of_Supply", "HSN_SAC", "Description", "Quantity", "GST_UQC", "Tax_Rate", "Taxable_Value",
                    "CGST", "SGST", "IGST", "Cess", "Notes",
                    "Supply_Category", "Supplier_GSTIN", "Document_No", "Document_Date", "Total_Value", "Place_of_Supply",
                    "Tax_Rate", "Taxable_Value")),
            Map.entry("amended_b2b", section(
                    "Original_Financial_Year", "Original_Invoice_No", "Original_Invoice_Date", "Revised_Invoice_No",
                    "Revised_Invoice_Date", "Recipient_GSTIN", "Place_of_Supply", "Supply_Flags_To_Confirm",
                    "Revised_Invoice_Value", "Tax_Rate", "Taxable_Value", "CGST", "SGST", "IGST", "Cess", "Notes",
                    "Original_Financial_Year", "Original_Invoice_No", "Original_Invoice_Date", "Revised_Invoice_No",
                    "Revised_Invoice_Date", "Recipient_GSTIN", "Tax_Rate", "Taxable_Value")),
            Map.entry("amended_b2cl", section(
                    "Original_Financial_Year", "Original_Invoice_No", "Original_Invoice_Date", "Revised_Invoice_No",
                    "Revised_Invoice_Date", "Original_Place_of_Supply", "Revised_Invoice_Value", "Tax_Rate",
                    "Taxable_Value", "IGST", "Cess", "Notes",
                    "Original_Financial_Year", "Original_Invoice_No", "Original_Invoice_Date", "Revised_Invoice_No",
                    "Revised_Invoice_Date", "Original_Place_of_Supply", "Tax_Rate", "Taxable_Value")),
            Map.entry("amended_exports", section(
                    "Original_Financial_Year", "Original_Invoice_No", "Original_Invoice_Date", "Revised_Invoice_No",
                    "Revised_Invoice_Date", "Port_Code", "Shipping_Bill_No", "Shipping_Bill_Date", "GST_Payment_Option",
                    "Invoice_Value", "Tax_Rate", "Taxable_Value", "IGST", "Cess", "Notes",
                    "Original_Financial_Year", "Original_Invoice_No", "Original_Invoice_Date", "Revised_Invoice_No",
                    "Revised_Invoice_Date", "Invoice_Value", "GST_Payment_Option", "Tax_Rate", "Taxable_Value")),
            Map.entry("amended_cdnr", section(
                    "Original_Financial_Year", "Original_Note_No", "Original_Note_Date", "Revised_Note_No",
                    "Revised_Note_Date", "Recipient_GSTIN", "Note_Type", "Note_Value", "Place_of_Supply", "Tax_Rate",
                    "Taxable_Value_Difference", "CGST_Difference", "SGST_Difference", "IGST_Difference", "Cess_Difference", "Notes",
                    "Original_Financial_Year", "Original_Note_No", "Original_Note_Date", "Revised_Note_No",
                    "Revised_Note_Date", "Recipient_GSTIN", "Note_Type", "Tax_Rate", "Taxable_Value_Difference")),
            Map.entry("amended_cdnur", section(
                    "Original_Financial_Year", "Original_Note_No", "Original_Note_Date", "Revised_Note_No",
                    "Revised_Note_Date", "Recipient_Type", "Note_Type", "Note_Value", "Place_of_Supply", "Tax_Rate",
                    "Taxable_Value_Difference", "IGST_Difference", "Cess_Difference", "Notes",
                    "Original_Financial_Year", "Original_Note_No", "Original_Note_Date", "Revised_Note_No",
                    "Revised_Note_Date", "Recipient_Type", "Note_Type", "Tax_Rate", "Taxable_Value_Difference")),
            Map.entry("amended_b2cs", section(
                    "Original_Financial_Year", "Original_Return_Period", "Original_Place_of_Supply", "Tax_Rate",
                    "Original_Taxable_Value", "Revised_Taxable_Value", "Taxable_Value_Difference", "CGST_Difference",
                    "SGST_Difference", "IGST_Difference", "Cess_Difference", "Notes",
                    "Original_Financial_Year", "Original_Return_Period", "Original_Place_of_Supply", "Tax_Rate",
                    "Taxable_Value_Difference")),
            Map.entry("amended_advances", section(
                    "Original_Financial_Year", "Original_Return_Period", "Place_of_Supply", "Tax_Rate",
                    "Revised_Gross_Advance", "Gross_Advance_Difference", "CGST_Difference", "SGST_Difference",
                    "IGST_Difference", "Cess_Difference", "Notes",
                    "Original_Financial_Year", "Original_Return_Period", "Place_of_Supply", "Tax_Rate", "Gross_Advance_Difference")),
            Map.entry("amended_advance_adjustment", section(
                    "Original_Financial_Year", "Original_Return_Period", "Place_of_Supply", "Tax_Rate",
                    "Revised_Gross_Advance_Adjusted", "Gross_Advance_Difference", "CGST_Difference", "SGST_Difference",
                    "IGST_Difference", "Cess_Difference", "Notes",
                    "Original_Financial_Year", "Original_Return_Period", "Place_of_Supply", "Tax_Rate", "Gross_Advance_Difference")),
            Map.entry("amended_eco", section(
                    "Original_Financial_Year", "Original_Return_Period", "ECO_GSTIN", "Liability_Type_TCS_or_9_5",
                    "Revised_Net_Taxable_Supplies", "Taxable_Value_Difference", "CGST_Difference", "SGST_Difference",
                    "IGST_Difference", "Cess_Difference", "Notes",
                    "Original_Financial_Year", "Original_Return_Period", "ECO_GSTIN", "Liability_Type_TCS_or_9_5",
                    "Taxable_Value_Difference")),
            Map.entry("amended_section_9_5", section(
                    "Original_Financial_Year", "Original_Return_Period", "Supply_Category", "Original_Document_No",
                    "Revised_Document_No", "Recipient_GSTIN", "Place_of_Supply", "Tax_Rate",
                    "Taxable_Value_Difference", "CGST_Difference", "SGST_Difference", "IGST_Difference",
                    "Cess_Difference", "Notes",
                    "Original_Financial_Year", "Original_Return_Period", "Supply_Category", "Original_Document_No",
                    "Revised_Document_No", "Place_of_Supply", "Tax_Rate", "Taxable_Value_Difference"))
    );

    private static final Map<String, Set<String>> ENUM_VALUES = Map.ofEntries(
            Map.entry("Portal_Table", Set.of("4A", "4B", "4C", "6B", "6C")),
            Map.entry("Reverse_Charge", Set.of("Yes", "No")),
            Map.entry("Deemed_Export", Set.of("Yes", "No")),
            Map.entry("Differential_Rate_Eligibility", Set.of("Yes", "No")),
            Map.entry("SEZ_Supply_Type", Set.of("None", "With payment", "Without payment")),
            Map.entry("SEZ_Payment_Status", Set.of("With payment", "Without payment")),
            Map.entry("GST_Payment_Option", Set.of("With payment", "Without payment")),
            Map.entry("Supply_Type", Set.of("INTRA", "INTER")),
            Map.entry("Note_Type", Set.of("Credit", "Debit", "Refund Voucher")),
            Map.entry("Supply_Category", Set.of("B2B", "B2C", "URP2B", "URP2C")),
            Map.entry("Liability_Type_TCS_or_9_5", Set.of("TCS", "9(5)"))
    );

    private static final Set<String> NUMERIC_FIELDS = Set.of(
            "Invoice_Value", "Revised_Invoice_Value", "Note_Value", "Tax_Rate", "Taxable_Value",
            "Taxable_Value_Difference", "Original_Taxable_Value", "Revised_Taxable_Value", "CGST", "SGST",
            "IGST", "Cess", "CGST_Difference", "SGST_Difference", "IGST_Difference", "Cess_Difference",
            "Nil_Rated_Value", "Exempt_Value", "Non_GST_Value", "Gross_Advance_Received",
            "Gross_Advance_Adjusted_Excluding_Tax", "Gross_Advance_Difference", "Revised_Gross_Advance",
            "Revised_Gross_Advance_Adjusted", "Net_Taxable_Supplies", "Revised_Net_Taxable_Supplies",
            "Total_Documents", "Cancelled_Documents", "Net_Issued_Documents", "Total_Value", "Quantity"
    );

    private static final Set<String> GSTIN_FIELDS = Set.of(
            "Supplier_GSTIN", "Recipient_GSTIN", "ECO_GSTIN"
    );

    private final Gstr1ManualEntryRepository entryRepository;
    private final TenantRepository tenantRepository;
    private final ObjectMapper objectMapper;

    public Gstr1ManualEntryService(
            Gstr1ManualEntryRepository entryRepository,
            TenantRepository tenantRepository,
            ObjectMapper objectMapper) {
        this.entryRepository = entryRepository;
        this.tenantRepository = tenantRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<Gstr1ManualEntryResponse> list(String period) {
        validatePeriod(period);
        int tenantId = requireTenantId();
        return entryRepository.findByTenant_IdAndReturnPeriodOrderBySectionKeyAscIdAsc(tenantId, period)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public Gstr1ManualEntryResponse create(Gstr1ManualEntryRequest request) {
        int tenantId = requireTenantId();
        Tenant tenant = tenantRepository.findByIdForInventoryRead((long) tenantId)
                .orElseThrow(() -> new AccessDeniedException("Access denied"));
        Map<String, String> values = validateAndNormalize(request);
        Gstr1ManualEntry entry = new Gstr1ManualEntry();
        entry.setTenant(tenant);
        entry.setReturnPeriod(request.period());
        entry.setSectionKey(request.section());
        entry.setEntryData(serialize(values));
        return toResponse(entryRepository.save(entry));
    }

    @Transactional
    public Gstr1ManualEntryResponse update(Long id, Gstr1ManualEntryRequest request) {
        int tenantId = requireTenantId();
        Map<String, String> values = validateAndNormalize(request);
        Gstr1ManualEntry entry = entryRepository.findByIdAndTenant_Id(id, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "GSTR-1 entry not found."));
        entry.setReturnPeriod(request.period());
        entry.setSectionKey(request.section());
        entry.setEntryData(serialize(values));
        return toResponse(entryRepository.save(entry));
    }

    @Transactional
    public void delete(Long id) {
        int tenantId = requireTenantId();
        Gstr1ManualEntry entry = entryRepository.findByIdAndTenant_Id(id, tenantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "GSTR-1 entry not found."));
        entryRepository.delete(entry);
    }

    private Map<String, String> validateAndNormalize(Gstr1ManualEntryRequest request) {
        if (request == null) {
            throw badRequest("A GSTR-1 entry is required.");
        }
        validatePeriod(request.period());
        SectionDefinition definition = SECTIONS.get(request.section());
        if (definition == null) {
            throw badRequest("Choose a supported GSTR-1 section.");
        }
        if (request.values() == null || request.values().isEmpty()
                || request.values().size() > definition.fields().size()) {
            throw badRequest("Enter the fields for this GSTR-1 section.");
        }

        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<String, String> item : request.values().entrySet()) {
            String field = item.getKey();
            if (!definition.fields().contains(field)) {
                throw badRequest("An unsupported field was submitted for this GSTR-1 section.");
            }
            String value = item.getValue() == null ? "" : item.getValue().trim();
            if (value.length() > MAX_VALUE_LENGTH) {
                throw badRequest("A field value is too long.");
            }
            if (value.isEmpty()) {
                continue;
            }
            if (GSTIN_FIELDS.contains(field)) {
                value = value.toUpperCase(Locale.ROOT);
            }
            validateField(field, value);
            values.put(field, value);
        }

        for (String required : definition.requiredFields()) {
            if (values.get(required) == null) {
                throw badRequest("Complete the required field: " + required.replace('_', ' ') + ".");
            }
        }
        if ("nil_exempt_non_gst".equals(request.section())
                && List.of("Nil_Rated_Value", "Exempt_Value", "Non_GST_Value").stream()
                .noneMatch(values::containsKey)) {
            throw badRequest("Enter at least one nil-rated, exempt, or non-GST value.");
        }
        if ("section_9_5".equals(request.section())
                && Set.of("B2B", "URP2B").contains(values.get("Supply_Category"))
                && values.get("Recipient_GSTIN") == null) {
            throw badRequest("Recipient GSTIN is required for this supply category.");
        }

        if (values.size() > 0) {
            String json = serialize(values);
            if (json.length() > MAX_ENTRY_JSON_LENGTH) {
                throw badRequest("The entry is too large.");
            }
        }
        return values;
    }

    private void validateField(String field, String value) {
        if (NUMERIC_FIELDS.contains(field)) {
            if (!value.matches("-?\\d+(\\.\\d{1,4})?")) {
                throw badRequest(field.replace('_', ' ') + " must be a number.");
            }
            try {
                BigDecimal numeric = new BigDecimal(value);
                if (numeric.precision() > 18 || Math.max(numeric.scale(), 0) > 4) {
                    throw badRequest(field.replace('_', ' ') + " has too many digits.");
                }
            } catch (NumberFormatException exception) {
                throw badRequest(field.replace('_', ' ') + " must be a number.");
            }
        }
        if (field.endsWith("_Date")) {
            try {
                LocalDate.parse(value);
            } catch (DateTimeParseException exception) {
                throw badRequest(field.replace('_', ' ') + " must be a valid date.");
            }
        }
        if (GSTIN_FIELDS.contains(field) && !value.toUpperCase(Locale.ROOT).matches(GSTIN_PATTERN)) {
            throw badRequest(field.replace('_', ' ') + " must be a valid 15-character GSTIN format.");
        }
        if (isDocumentNumberField(field)
                && (value.length() > 16 || !value.matches("[A-Za-z0-9/-]+"))) {
            throw badRequest(field.replace('_', ' ') + " must use up to 16 letters, numbers, hyphens, or slashes.");
        }
        if ("Shipping_Bill_No".equals(field) && !value.matches("\\d{3,15}")) {
            throw badRequest("Shipping bill number must contain 3 to 15 digits.");
        }
        if ("Place_of_Supply".equals(field) || "Original_Place_of_Supply".equals(field)) {
            if (!GST_STATE_CODES.contains(value)) {
                throw badRequest(field.replace('_', ' ') + " must be a valid two-digit GST state code.");
            }
        }
        Set<String> choices = ENUM_VALUES.get(field);
        if (choices != null && !choices.contains(value)) {
            throw badRequest("Choose a valid value for " + field.replace('_', ' ') + ".");
        }
        if (field.equals("Original_Financial_Year") && !value.matches("\\d{4}-\\d{2}")) {
            throw badRequest("Financial year must use the format YYYY-YY.");
        }
        if (field.equals("Original_Return_Period")) {
            validatePeriod(value);
        }
    }

    private void validatePeriod(String period) {
        if (period == null) {
            throw badRequest("A return period is required.");
        }
        try {
            if (period.matches("\\d{4}-\\d{2}")) {
                YearMonth.parse(period);
                return;
            }
            if (period.matches("\\d{4}-Q[1-4]")) {
                Integer.parseInt(period.substring(0, 4));
                return;
            }
        } catch (DateTimeParseException | NumberFormatException exception) {
            throw badRequest("Return period must use YYYY-MM or YYYY-Q1 format.");
        }
        throw badRequest("Return period must use YYYY-MM or YYYY-Q1 format.");
    }

    private int requireTenantId() {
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

    private String serialize(Map<String, String> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize GSTR-1 entry.", exception);
        }
    }

    private Gstr1ManualEntryResponse toResponse(Gstr1ManualEntry entry) {
        Map<String, String> values;
        try {
            values = objectMapper.readValue(entry.getEntryData(), ENTRY_MAP_TYPE);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Stored GSTR-1 entry data is invalid.", exception);
        }
        return new Gstr1ManualEntryResponse(
                entry.getId(),
                entry.getReturnPeriod(),
                entry.getSectionKey(),
                values,
                entry.getCreatedAt(),
                entry.getUpdatedAt());
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private boolean isDocumentNumberField(String field) {
        return field.equals("Invoice_No")
                || field.equals("Note_No")
                || field.equals("Document_No")
                || field.endsWith("_Invoice_No")
                || field.endsWith("_Note_No")
                || field.endsWith("_Document_No")
                || field.equals("Revised_Invoice_No")
                || field.equals("Revised_Note_No")
                || field.equals("Revised_Document_No")
                || field.equals("Series_From")
                || field.equals("Series_To");
    }

    private static SectionDefinition section(String... fieldsAndRequiredFields) {
        List<String> fields = new ArrayList<>();
        List<String> requiredFields = new ArrayList<>();
        for (String field : fieldsAndRequiredFields) {
            if (fields.contains(field)) {
                requiredFields.add(field);
            } else {
                fields.add(field);
            }
        }
        return new SectionDefinition(List.copyOf(fields), List.copyOf(requiredFields));
    }

    private record SectionDefinition(List<String> fields, List<String> requiredFields) {
    }
}
