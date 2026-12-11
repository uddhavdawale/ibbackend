package org.ib.ibbackend.controller;

import org.ib.ibbackend.entity.Invoice;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.InvoiceRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InvoiceListPerformanceTest {
    @AfterEach
    void clearRequestContexts() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void resolvesCurrentUserOnceForEveryInvoiceInThePage() {
        TenantContext.setCurrentTenant(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("owner@example.com", null, List.of()));

        InvoiceRepository invoiceRepository = mock(InvoiceRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        InvoiceController controller = new InvoiceController();
        ReflectionTestUtils.setField(controller, "invoiceRepository", invoiceRepository);
        ReflectionTestUtils.setField(controller, "userRepository", userRepository);

        User currentUser = new User();
        currentUser.setId(19L);
        when(userRepository.findByEmail("owner@example.com")).thenReturn(Optional.of(currentUser));

        Invoice firstInvoice = invoice(1L);
        Invoice secondInvoice = invoice(2L);
        when(invoiceRepository.findByTenantId(eq(7L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(firstInvoice, secondInvoice)));

        Page<Map<String, Object>> response = controller.getInvoices(0, 2, null, null, "").getBody();

        assertThat(response).isNotNull();
        assertThat(response.getContent())
                .extracting(invoice -> invoice.get("userId"))
                .containsExactly(19L, 19L);
        verify(userRepository, times(1)).findByEmail("owner@example.com");
    }

    private Invoice invoice(Long id) {
        Invoice invoice = new Invoice();
        invoice.setId(id);
        invoice.setInvoiceNo("INV-" + id);
        invoice.setGrandTotal(new BigDecimal("10.00"));
        invoice.setPaidAmount(BigDecimal.ZERO);
        return invoice;
    }
}
