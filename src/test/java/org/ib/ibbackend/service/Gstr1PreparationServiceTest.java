package org.ib.ibbackend.service;

import org.ib.ibbackend.entity.Invoice;
import org.ib.ibbackend.entity.InvoiceItem;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.repository.InvoiceRepository;
import org.ib.ibbackend.repository.TenantRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Gstr1PreparationServiceTest {
    @Test
    void groupsB2bAndB2cInvoicesAndAggregatesTaxByHsn() {
        InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        Tenant tenant = new Tenant();
        tenant.setId(17);
        tenant.setGstin("27ABCDE1234F1Z5");
        when(tenantRepository.findByIdForInventoryRead(17L)).thenReturn(Optional.of(tenant));

        Invoice b2b = invoice("INV-1", "27ABCDE1234F1Z5", new BigDecimal("100.00"),
                new BigDecimal("9.00"), new BigDecimal("9.00"), BigDecimal.ZERO);
        Invoice b2c = invoice("INV-2", null, new BigDecimal("100.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("18.00"));
        when(invoiceRepository.findForGstr1ByTenantIdAndDateRange(
                eq(17L), any(LocalDate.class), any(LocalDate.class), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(b2b, b2c)));

        Map<String, Object> report = new Gstr1PreparationService(invoiceRepository, tenantRepository)
                .prepare(17L, "2026-12");

        assertThat(report).containsEntry("period", "2026-12");
        assertThat(report).containsEntry("invoiceCount", 2);
        assertThat(report).containsEntry("b2bInvoiceCount", 1);
        assertThat(report).containsEntry("b2cInvoiceCount", 1);
        assertThat(report).containsEntry("b2cLargeInvoiceCount", 0);
        assertThat(report).containsEntry("b2cOthersInvoiceCount", 1);
        assertThat(report).containsEntry("hsnSummarySplitBySupplyType", true);
        assertThat(report).containsEntry("readyForReview", true);
        Map<?, ?> totals = (Map<?, ?>) report.get("totals");
        assertThat(totals.get("taxableValue")).isEqualTo(new BigDecimal("200.00"));
        assertThat(totals.get("totalTax")).isEqualTo(new BigDecimal("36.00"));
        assertThat(totals.get("invoiceValue")).isEqualTo(new BigDecimal("236.00"));
        List<?> hsnSummary = (List<?>) report.get("hsnSummary");
        assertThat(hsnSummary).hasSize(1);
        assertThat(((Map<?, ?>) hsnSummary.get(0)).get("quantity")).isEqualTo(4);
        assertThat(((Map<?, ?>) hsnSummary.get(0)).get("taxableValue")).isEqualTo(new BigDecimal("200.00"));
        assertThat((List<?>) report.get("hsnB2bSummary")).hasSize(1);
        assertThat((List<?>) report.get("hsnB2cSummary")).hasSize(1);
        List<?> b2cOthers = (List<?>) report.get("b2cOthersSummary");
        assertThat(b2cOthers).hasSize(1);
        assertThat(((Map<?, ?>) b2cOthers.get(0)).get("placeOfSupply")).isEqualTo("27");
        assertThat(((Map<?, ?>) b2cOthers.get(0)).get("invoiceCount")).isEqualTo(1);
    }

    @Test
    void classifiesCurrentB2cLargeByInterstateInvoiceValueAndAggregatesOthersByStateAndRate() {
        InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        Tenant tenant = new Tenant();
        tenant.setId(17);
        tenant.setGstin("27ABCDE1234F1Z5");
        when(tenantRepository.findByIdForInventoryRead(17L)).thenReturn(Optional.of(tenant));

        Invoice atThreshold = invoice("INV-100K", null, new BigDecimal("100.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("18.00"));
        atThreshold.setPlaceOfSupplyState("29");
        atThreshold.setGrandTotal(new BigDecimal("100000.00"));

        Invoice aboveThreshold = invoice("INV-100K-PLUS", null, new BigDecimal("100.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("18.00"));
        aboveThreshold.setPlaceOfSupplyState("29");
        aboveThreshold.setGrandTotal(new BigDecimal("100000.01"));

        Invoice largeIntraState = invoice("INV-INTRA", null, new BigDecimal("100.00"),
                new BigDecimal("9.00"), new BigDecimal("9.00"), BigDecimal.ZERO);
        largeIntraState.setGrandTotal(new BigDecimal("200000.00"));

        when(invoiceRepository.findForGstr1ByTenantIdAndDateRange(
                eq(17L), any(LocalDate.class), any(LocalDate.class), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(atThreshold, aboveThreshold, largeIntraState)));

        Map<String, Object> report = new Gstr1PreparationService(invoiceRepository, tenantRepository)
                .prepare(17L, "2026-12");

        assertThat(report).containsEntry("b2cLargeInvoiceCount", 1);
        assertThat(report).containsEntry("b2cOthersInvoiceCount", 2);
        assertThat((List<?>) report.get("b2cLargeInvoices")).hasSize(1);
        List<?> summaries = (List<?>) report.get("b2cOthersSummary");
        assertThat(summaries).hasSize(2);
        assertThat(((Map<?, ?>) summaries.get(0)).get("placeOfSupply")).isEqualTo("29");
        assertThat(((Map<?, ?>) summaries.get(1)).get("placeOfSupply")).isEqualTo("27");
    }

    @Test
    void usesTheOlderB2cLargeThresholdForInvoicesBeforeAugust2024() {
        InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        Tenant tenant = new Tenant();
        tenant.setId(17);
        tenant.setGstin("27ABCDE1234F1Z5");
        when(tenantRepository.findByIdForInventoryRead(17L)).thenReturn(Optional.of(tenant));

        Invoice atThreshold = invoice("INV-250K", null, new BigDecimal("100.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("18.00"));
        atThreshold.setDate(LocalDate.of(2024, 7, 31));
        atThreshold.setPlaceOfSupplyState("29");
        atThreshold.setGrandTotal(new BigDecimal("250000.00"));

        Invoice aboveThreshold = invoice("INV-250K-PLUS", null, new BigDecimal("100.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("18.00"));
        aboveThreshold.setDate(LocalDate.of(2024, 7, 31));
        aboveThreshold.setPlaceOfSupplyState("29");
        aboveThreshold.setGrandTotal(new BigDecimal("250000.01"));

        when(invoiceRepository.findForGstr1ByTenantIdAndDateRange(
                eq(17L), any(LocalDate.class), any(LocalDate.class), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(atThreshold, aboveThreshold)));

        Map<String, Object> report = new Gstr1PreparationService(invoiceRepository, tenantRepository)
                .prepare(17L, "2024-07");

        assertThat(report).containsEntry("b2cLargeInvoiceCount", 1);
        assertThat(report).containsEntry("b2cOthersInvoiceCount", 1);
        assertThat(report).containsEntry("hsnSummarySplitBySupplyType", false);
    }

    @Test
    void doesNotClassifyB2cInvoiceWhenPlaceOfSupplyIsInvalid() {
        InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        Tenant tenant = new Tenant();
        tenant.setId(17);
        tenant.setGstin("27ABCDE1234F1Z5");
        when(tenantRepository.findByIdForInventoryRead(17L)).thenReturn(Optional.of(tenant));

        Invoice invoice = invoice("INV-NO-POS", null, new BigDecimal("100.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("18.00"));
        invoice.setPlaceOfSupplyState("Unknown");
        when(invoiceRepository.findForGstr1ByTenantIdAndDateRange(
                eq(17L), any(LocalDate.class), any(LocalDate.class), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(invoice)));

        Map<String, Object> report = new Gstr1PreparationService(invoiceRepository, tenantRepository)
                .prepare(17L, "2026-12");

        assertThat(report).containsEntry("unclassifiedInvoiceCount", 1);
        assertThat(report).containsEntry("b2cLargeInvoiceCount", 0);
        assertThat(report).containsEntry("b2cOthersInvoiceCount", 0);
        assertThat(report).containsEntry("readyForReview", false);
    }

    @Test
    void blocksInvoiceNumbersThatDoNotMeetGstr1LengthAndCharacterRules() {
        InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        Tenant tenant = new Tenant();
        tenant.setId(17);
        tenant.setGstin("27ABCDE1234F1Z5");
        when(tenantRepository.findByIdForInventoryRead(17L)).thenReturn(Optional.of(tenant));

        Invoice invoice = invoice("INV-20261210230156-1234", "27ABCDE1234F1Z5",
                new BigDecimal("100.00"), new BigDecimal("9.00"), new BigDecimal("9.00"), BigDecimal.ZERO);
        when(invoiceRepository.findForGstr1ByTenantIdAndDateRange(
                eq(17L), any(LocalDate.class), any(LocalDate.class), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(invoice)));

        Map<String, Object> report = new Gstr1PreparationService(invoiceRepository, tenantRepository)
                .prepare(17L, "2026-12");

        List<?> issues = (List<?>) report.get("issues");
        assertThat(issues)
                .anySatisfy(issue -> assertThat(((Map<?, ?>) issue).get("code"))
                        .isEqualTo("INVALID_INVOICE_NUMBER"));
        assertThat(report).containsEntry("readyForReview", false);
    }

    @Test
    void quarterPeriodQueriesTheWholeQuarter() {
        InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
        TenantRepository tenantRepository = mock(TenantRepository.class);
        Tenant tenant = new Tenant();
        tenant.setId(17);
        tenant.setGstin("27ABCDE1234F1Z5");
        when(tenantRepository.findByIdForInventoryRead(17L)).thenReturn(Optional.of(tenant));
        when(invoiceRepository.findForGstr1ByTenantIdAndDateRange(
                eq(17L), any(LocalDate.class), any(LocalDate.class), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        new Gstr1PreparationService(invoiceRepository, tenantRepository).prepare(17L, "2026-Q4");

        verify(invoiceRepository).findForGstr1ByTenantIdAndDateRange(
                eq(17L), eq(LocalDate.of(2026, 10, 1)), eq(LocalDate.of(2026, 12, 31)),
                eq(Invoice.InvoiceStatus.CANCELLED), any(Pageable.class));
    }

    @Test
    void rejectsUnsupportedPeriodFormats() {
        Gstr1PreparationService service = new Gstr1PreparationService(
                mock(InvoiceRepository.class), mock(TenantRepository.class));

        assertThatThrownBy(() -> service.prepare(17L, "2026-13"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("GSTR-1 period");
    }

    private Invoice invoice(
            String invoiceNo,
            String buyerGstin,
            BigDecimal taxable,
            BigDecimal cgst,
            BigDecimal sgst,
            BigDecimal igst
    ) {
        InvoiceItem item = new InvoiceItem();
        item.setName("Notebook");
        item.setHsn("4820");
        item.setQty(2);
        item.setUnit("piece");
        item.setGstRate(new BigDecimal("18"));
        item.setCalculatedAmounts(taxable, cgst.add(sgst).add(igst), taxable.add(cgst).add(sgst).add(igst));
        item.setTaxComponents(cgst, sgst, igst);

        Invoice invoice = new Invoice();
        invoice.setInvoiceNo(invoiceNo);
        invoice.setCustomerGstin(buyerGstin);
        invoice.setDate(LocalDate.of(2026, 12, 10));
        invoice.setPlaceOfSupplyState("27");
        invoice.setIssuerGstin("27ABCDE1234F1Z5");
        invoice.setSubtotal(taxable);
        invoice.setGstAmount(cgst.add(sgst).add(igst));
        invoice.setGrandTotal(taxable.add(cgst).add(sgst).add(igst));
        invoice.setItems(List.of(item));
        return invoice;
    }
}
