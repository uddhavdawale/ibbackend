package org.ib.ibbackend.controller;

import org.ib.ibbackend.dto.ProductUpsertRequest;
import org.ib.ibbackend.dto.ProductResponse;
import org.ib.ibbackend.dto.InventoryValueResponse;
import org.ib.ibbackend.entity.InventoryMovement;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.service.InventorySecurityService;
import org.ib.ibbackend.service.HsnTaxRateService;
import org.ib.ibbackend.pharmacy.service.PharmacyInventoryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.access.AccessDeniedException;

@ExtendWith(MockitoExtension.class)
class ProductControllerTest {

    @Mock
    private ProductRepository productRepository;

    @Mock
    private InventorySecurityService inventorySecurityService;

    @Mock
    private PharmacyInventoryService pharmacyInventoryService;

    @Mock
    private HsnTaxRateService hsnTaxRateService;

    @InjectMocks
    private ProductController productController;

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldApplyManualProductQuantityOnlyOnce() {
        TenantContext.setCurrentTenant(1L);

        ProductUpsertRequest request = new ProductUpsertRequest();
        request.setName("Manual product");
        request.setSku("MANUAL-1");
        request.setQuantity(7);

        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> {
            Product product = invocation.getArgument(0);
            product.setId(42L);
            return product;
        });
        Product stockedProduct = new Product();
        stockedProduct.setId(42L);
        stockedProduct.setQuantity(7);
        when(inventorySecurityService.applyMovement(
                eq(42L),
                eq(7),
                eq(InventoryMovement.MovementType.ADJUSTMENT),
                eq("PRODUCT_CREATE"),
                eq("42"),
                eq("Initial stock set during product creation"),
                eq(false)
        )).thenReturn(stockedProduct);

        ResponseEntity<?> response = productController.addProduct(request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        assertEquals(7, ((Product) response.getBody()).getQuantity());
        verify(productRepository).save(org.mockito.ArgumentMatchers.argThat(
                product -> product.getQuantity() == 0
        ));
        verify(inventorySecurityService).applyMovement(
                42L,
                7,
                InventoryMovement.MovementType.ADJUSTMENT,
                "PRODUCT_CREATE",
                "42",
                "Initial stock set during product creation",
                false
        );
    }

    @Test
    void pharmacyProductPersistsTheConfiguredInventoryAndPurchaseUnits() {
        TenantContext.setCurrentTenant(1L);
        when(pharmacyInventoryService.isPharmacyTenant(1L)).thenReturn(true);
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> {
            Product product = invocation.getArgument(0);
            product.setId(43L);
            return product;
        });

        ProductUpsertRequest request = new ProductUpsertRequest();
        request.setName("Paracetamol");
        request.setSku("PARA-500");
        request.setQuantity(0);
        request.setPrice(new BigDecimal("2.00"));
        request.setInventoryUnit("tablet");
        request.setPurchaseUnit("strip");
        request.setUnitsPerPurchaseUnit(12);

        ResponseEntity<?> response = productController.addProduct(request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        Product saved = (Product) response.getBody();
        assertEquals("tablet", saved.getInventoryUnit());
        assertEquals("strip", saved.getPurchaseUnit());
        assertEquals(12, saved.getUnitsPerPurchaseUnit());
    }

    @Test
    void retailProductCanUseConfiguredPurchaseAndInventoryUnits() {
        TenantContext.setCurrentTenant(1L);
        when(productRepository.save(any(Product.class))).thenAnswer(invocation -> {
            Product product = invocation.getArgument(0);
            product.setId(44L);
            return product;
        });

        ProductUpsertRequest request = new ProductUpsertRequest();
        request.setName("Clothing pack");
        request.setSku("CLOTH-PACK");
        request.setQuantity(0);
        request.setPrice(new BigDecimal("25.00"));
        request.setInventoryUnit("piece");
        request.setPurchaseUnit("bundle");
        request.setUnitsPerPurchaseUnit(6);

        ResponseEntity<?> response = productController.addProduct(request);

        assertEquals(HttpStatus.CREATED, response.getStatusCode());
        Product saved = (Product) response.getBody();
        assertEquals("piece", saved.getInventoryUnit());
        assertEquals("bundle", saved.getPurchaseUnit());
        assertEquals(6, saved.getUnitsPerPurchaseUnit());
    }

    @Test
    void inventoryValueUsesTheAuthenticatedTenant() {
        TenantContext.setCurrentTenant(9L);
        when(productRepository.getInventoryValueByTenantId(9L))
                .thenReturn(new BigDecimal("1250.75"));

        ResponseEntity<InventoryValueResponse> response = productController.getInventoryValue();

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals(new BigDecimal("1250.75"), response.getBody().inventoryValue());
        verify(productRepository).getInventoryValueByTenantId(9L);
    }

    @Test
    void inventoryValueRequiresTenantContext() {
        TenantContext.clear();

        assertThrows(AccessDeniedException.class, () -> productController.getInventoryValue());
        verifyNoInteractions(productRepository);
    }

    @Test
    void getProductByIdReturnsOnlyTheAuthenticatedTenantsProduct() {
        TenantContext.setCurrentTenant(9L);
        Product product = new Product();
        product.setId(42L);
        product.setName("Test product");
        product.setSku("TEST-42");
        product.setQuantity(5);
        product.setPrice(new BigDecimal("12.50"));
        when(productRepository.findByIdAndTenantId(42L, 9L)).thenReturn(Optional.of(product));
        when(hsnTaxRateService.ratesForProducts(anyList())).thenReturn(Map.of());

        ResponseEntity<ProductResponse> response = productController.getProductById(42L);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("Test product", response.getBody().name());
        assertEquals(5, response.getBody().quantity());
        verify(productRepository).findByIdAndTenantId(42L, 9L);
    }

    @Test
    void getProductByIdReturnsNotFoundWhenProductIsOutsideTheTenant() {
        TenantContext.setCurrentTenant(9L);
        when(productRepository.findByIdAndTenantId(42L, 9L)).thenReturn(Optional.empty());

        ResponseEntity<ProductResponse> response = productController.getProductById(42L);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        verify(productRepository).findByIdAndTenantId(42L, 9L);
    }

    @Test
    void getProductByIdRequiresTenantContext() {
        TenantContext.clear();

        assertThrows(AccessDeniedException.class, () -> productController.getProductById(42L));
        verifyNoInteractions(productRepository);
    }
}
