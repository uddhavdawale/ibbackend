package org.ib.ibbackend.controller;

import org.ib.ibbackend.dto.ProductResponse;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.pharmacy.service.PharmacyInventoryService;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.service.HsnTaxRateService;
import org.ib.ibbackend.service.InventorySecurityService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductCatalogParityTest {

    @Mock
    private ProductRepository productRepository;

    @Mock
    private HsnTaxRateService hsnTaxRateService;

    @Mock
    private InventorySecurityService inventorySecurityService;

    @Mock
    private PharmacyInventoryService pharmacyInventoryService;

    @InjectMocks
    private ProductController productController;

    @InjectMocks
    private BillingController billingController;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void inventoryAndBillingCatalogsShareScopedMembershipAcrossBoundedPages() {
        TenantContext.setCurrentTenant(11L);
        List<Product> catalog = IntStream.rangeClosed(1, 205)
                .mapToObj(this::product)
                .collect(Collectors.toList());
        when(hsnTaxRateService.ratesForProducts(anyCollection())).thenReturn(Map.of());
        when(hsnTaxRateService.rateStatus(isNull(), anyMap())).thenReturn("HSN_MISSING");
        when(productRepository.findByTenantId(eq(11L), any(Pageable.class)))
                .thenAnswer(invocation -> pageFromCatalog(catalog, invocation.getArgument(1)));

        Set<Long> inventoryIds = new HashSet<>();
        Set<Long> billingIds = new HashSet<>();
        ProductResponse inventoryProductWithoutHsn = null;
        Product billingProductWithoutHsn = null;

        for (int pageNumber = 0; pageNumber < 3; pageNumber++) {
            Page<ProductResponse> inventoryPage = productController
                    .getProducts(pageNumber, 100, "", "id", "asc")
                    .getBody();
            Page<Product> billingPage = billingController
                    .getBillingProducts(pageNumber, 100)
                    .getBody();

            assertEquals(pageNumber, inventoryPage.getNumber());
            assertEquals(pageNumber, billingPage.getNumber());
            assertEquals(100, inventoryPage.getSize());
            assertEquals(100, billingPage.getSize());
            assertEquals(205, inventoryPage.getTotalElements());
            assertEquals(205, billingPage.getTotalElements());
            assertEquals(3, inventoryPage.getTotalPages());
            assertEquals(3, billingPage.getTotalPages());

            inventoryIds.addAll(inventoryPage.getContent().stream()
                    .map(ProductResponse::id)
                    .collect(Collectors.toSet()));
            billingIds.addAll(billingPage.getContent().stream()
                    .map(Product::getId)
                    .collect(Collectors.toSet()));
            if (pageNumber == 0) {
                inventoryProductWithoutHsn = inventoryPage.getContent().get(0);
            }
            if (pageNumber == 2) {
                billingProductWithoutHsn = billingPage.getContent().stream()
                        .filter(product -> product.getId().equals(1L))
                        .findFirst()
                        .orElse(null);
            }
        }

        Set<Long> expectedIds = IntStream.rangeClosed(1, 205)
                .mapToObj(Long::valueOf)
                .collect(Collectors.toSet());
        assertEquals(expectedIds, inventoryIds);
        assertEquals(expectedIds, billingIds);
        assertEquals(205, inventoryIds.size());
        assertEquals(205, billingIds.size());

        assertEquals(1L, inventoryProductWithoutHsn.id());
        assertEquals("SKU-1", inventoryProductWithoutHsn.sku());
        assertEquals(new BigDecimal("4.99"), inventoryProductWithoutHsn.price());
        assertEquals(1, inventoryProductWithoutHsn.quantity());
        assertEquals("HSN_MISSING", inventoryProductWithoutHsn.gstRateStatus());
        assertTrue(billingProductWithoutHsn != null);
        assertEquals("SKU-1", billingProductWithoutHsn.getSku());
        assertEquals(new BigDecimal("4.99"), billingProductWithoutHsn.getPrice());
        assertEquals("HSN_MISSING", billingProductWithoutHsn.getGstRateStatus());

        verify(productRepository, times(6)).findByTenantId(eq(11L), any(Pageable.class));
    }

    @Test
    void bothCatalogsReturnAValidEmptyPageForTheAuthenticatedTenant() {
        TenantContext.setCurrentTenant(11L);
        when(hsnTaxRateService.ratesForProducts(anyCollection())).thenReturn(Map.of());
        when(productRepository.findByTenantId(eq(11L), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 100), 0));

        Page<ProductResponse> inventoryPage = productController
                .getProducts(0, 100, "", "id", "asc")
                .getBody();
        Page<Product> billingPage = billingController
                .getBillingProducts(0, 100)
                .getBody();

        assertTrue(inventoryPage.getContent().isEmpty());
        assertTrue(billingPage.getContent().isEmpty());
        assertEquals(0, inventoryPage.getTotalElements());
        assertEquals(0, billingPage.getTotalElements());
        assertEquals(0, inventoryPage.getTotalPages());
        assertEquals(0, billingPage.getTotalPages());
    }

    @Test
    void bothCatalogsRejectRequestsWithoutAuthenticatedTenantScope() {
        TenantContext.clear();

        assertThrows(AccessDeniedException.class,
                () -> productController.getProducts(0, 100, "", "id", "asc"));
        assertThrows(AccessDeniedException.class,
                () -> billingController.getBillingProducts(0, 100));
        verifyNoInteractions(productRepository);
    }

    private Page<Product> pageFromCatalog(List<Product> catalog, Pageable pageable) {
        List<Product> ordered = new ArrayList<>(catalog);
        Sort.Order idOrder = pageable.getSort().getOrderFor("id");
        if (idOrder != null && idOrder.isDescending()) {
            ordered.sort((first, second) -> second.getId().compareTo(first.getId()));
        } else {
            ordered.sort((first, second) -> first.getId().compareTo(second.getId()));
        }

        int start = Math.toIntExact(pageable.getOffset());
        int end = Math.min(start + pageable.getPageSize(), ordered.size());
        List<Product> content = start >= ordered.size()
                ? List.of()
                : ordered.subList(start, end);
        return new PageImpl<>(content, pageable, ordered.size());
    }

    private Product product(int id) {
        Product product = new Product();
        product.setId((long) id);
        product.setName("Product " + id);
        product.setSku("SKU-" + id);
        product.setQuantity(id);
        product.setPrice(new BigDecimal("4.99"));
        product.setMrp(new BigDecimal("5.99"));
        if (id != 1) {
            product.setHsnSac("1234");
        }
        Tenant tenant = new Tenant();
        tenant.setId(11);
        product.setTenant(tenant);
        return product;
    }
}
