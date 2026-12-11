package org.ib.ibbackend.service;

import org.ib.ibbackend.dto.PromotionOfferCreateRequest;
import org.ib.ibbackend.dto.PromotionOfferResponse;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.PromotionOffer;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.repository.PromotionOfferRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PromotionOfferServiceTest {
    private static final Integer TENANT_ID = 7;
    private static final Long PRODUCT_ID = 12L;
    private static final String OWNER_EMAIL = "owner@example.com";

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void createsTenantScopedOfferWithServerGeneratedCodeAndDiscountPreview() {
        PromotionOfferRepository offerRepository = mock(PromotionOfferRepository.class);
        ProductRepository productRepository = mock(ProductRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        PromotionOfferService service = new PromotionOfferService(
                offerRepository, productRepository, userRepository);
        prepareTenantUser(userRepository);
        Product product = product();
        when(productRepository.findByIdAndTenantId(PRODUCT_ID, TENANT_ID.longValue()))
                .thenReturn(Optional.of(product));
        when(offerRepository.existsByTenantIdAndNormalizedCode(eq(TENANT_ID), any()))
                .thenReturn(false);
        when(offerRepository.save(any(PromotionOffer.class))).thenAnswer(invocation -> {
            PromotionOffer offer = invocation.getArgument(0);
            offer.setId(44L);
            return offer;
        });
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));

        PromotionOfferResponse response = service.create(new PromotionOfferCreateRequest(
                "Notebook deal",
                PRODUCT_ID,
                "PERCENTAGE",
                new BigDecimal("10"),
                today,
                today.plusDays(7),
                25));

        assertEquals(44L, response.id());
        assertEquals("Notebook deal", response.name());
        assertEquals("Notebook", response.productName());
        assertEquals(new BigDecimal("100.00"), response.originalPrice());
        assertEquals(new BigDecimal("10.00"), response.discountAmount());
        assertEquals(new BigDecimal("90.00"), response.offerPrice());
        assertEquals(25, response.maxRedemptions());
        assertEquals(0, response.redemptionCount());
        assertEquals(true, response.code().matches("IBSAVE-[A-HJ-NP-Z2-9]{8}"));
        verify(offerRepository).save(any(PromotionOffer.class));
    }

    @Test
    void rejectsDiscountThatWouldMakeTheProductFree() {
        PromotionOfferRepository offerRepository = mock(PromotionOfferRepository.class);
        ProductRepository productRepository = mock(ProductRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        PromotionOfferService service = new PromotionOfferService(
                offerRepository, productRepository, userRepository);
        prepareTenantUser(userRepository);
        when(productRepository.findByIdAndTenantId(PRODUCT_ID, TENANT_ID.longValue()))
                .thenReturn(Optional.of(product()));
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                service.create(new PromotionOfferCreateRequest(
                        "Free item",
                        PRODUCT_ID,
                        "FIXED_AMOUNT",
                        new BigDecimal("100"),
                        today,
                        today.plusDays(1),
                        null)));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        verify(offerRepository, never()).save(any(PromotionOffer.class));
    }

    @Test
    void redemptionLockEnforcesTheGlobalUsageLimit() {
        PromotionOfferRepository offerRepository = mock(PromotionOfferRepository.class);
        ProductRepository productRepository = mock(ProductRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        PromotionOfferService service = new PromotionOfferService(
                offerRepository, productRepository, userRepository);
        PromotionOffer offer = offer(1, 0);
        when(offerRepository.findByTenantAndCodeForUpdate(TENANT_ID, "IBSAVE-ABCDEFG2"))
                .thenReturn(Optional.of(offer));
        when(productRepository.findByIdAndTenantIdForUpdate(PRODUCT_ID, TENANT_ID.longValue()))
                .thenReturn(Optional.of(product()));

        PromotionOfferService.AppliedOffer applied = service.reserveForInvoice(
                TENANT_ID.longValue(), " ibsave-abcdefg2 ", List.of(PRODUCT_ID));

        assertEquals(new BigDecimal("90.00"), applied.offerPrice());
        assertEquals(1, offer.getRedemptionCount());
        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                service.reserveForInvoice(TENANT_ID.longValue(), "IBSAVE-ABCDEFG2", List.of(PRODUCT_ID)));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
    }

    @Test
    void redemptionRejectsBillsWithoutTheEligibleProduct() {
        PromotionOfferRepository offerRepository = mock(PromotionOfferRepository.class);
        ProductRepository productRepository = mock(ProductRepository.class);
        PromotionOfferService service = new PromotionOfferService(
                offerRepository, productRepository, mock(UserRepository.class));
        when(offerRepository.findByTenantAndCodeForUpdate(TENANT_ID, "IBSAVE-ABCDEFG2"))
                .thenReturn(Optional.of(offer(null, 0)));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () ->
                service.reserveForInvoice(TENANT_ID.longValue(), "IBSAVE-ABCDEFG2", List.of(999L)));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        verify(productRepository, never()).findByIdAndTenantIdForUpdate(any(), any());
    }

    private static void prepareTenantUser(UserRepository userRepository) {
        Tenant tenant = new Tenant();
        tenant.setId(TENANT_ID);
        User user = new User();
        user.setId(22L);
        user.setEmail(OWNER_EMAIL);
        user.setRole("store_admin");
        user.setTenant(tenant);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(OWNER_EMAIL, null, List.of()));
        TenantContext.setCurrentTenant(TENANT_ID.longValue());
        when(userRepository.findByEmail(OWNER_EMAIL)).thenReturn(Optional.of(user));
    }

    private static Product product() {
        Product product = new Product();
        product.setId(PRODUCT_ID);
        product.setName("Notebook");
        product.setPrice(new BigDecimal("100"));
        return product;
    }

    private static PromotionOffer offer(Integer maxRedemptions, int redemptionCount) {
        PromotionOffer offer = new PromotionOffer();
        offer.setId(44L);
        offer.setTenantId(TENANT_ID);
        offer.setProductId(PRODUCT_ID);
        offer.setProductName("Notebook");
        offer.setName("Notebook deal");
        offer.setCode("IBSAVE-ABCDEFG2");
        offer.setNormalizedCode("IBSAVE-ABCDEFG2");
        offer.setDiscountType(PromotionOffer.DiscountType.PERCENTAGE);
        offer.setDiscountValue(new BigDecimal("10"));
        offer.setOriginalPrice(new BigDecimal("100"));
        offer.setStartsOn(LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1));
        offer.setEndsOn(LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1));
        offer.setMaxRedemptions(maxRedemptions);
        offer.setRedemptionCount(redemptionCount);
        offer.setActive(true);
        return offer;
    }
}
