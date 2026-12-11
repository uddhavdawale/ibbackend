package org.ib.ibbackend.service;

import org.ib.ibbackend.dto.PromotionOfferCreateRequest;
import org.ib.ibbackend.dto.PromotionOfferResponse;
import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.entity.PromotionOffer;
import org.ib.ibbackend.entity.User;
import org.ib.ibbackend.filter.TenantContext;
import org.ib.ibbackend.repository.ProductRepository;
import org.ib.ibbackend.repository.PromotionOfferRepository;
import org.ib.ibbackend.repository.UserRepository;
import org.ib.ibbackend.security.UserRolePolicy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.Locale;

@Service
public class PromotionOfferService {
    private static final int MAX_PAGE_SIZE = 100;
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final ZoneId BUSINESS_TIME_ZONE = ZoneId.of("Asia/Kolkata");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final PromotionOfferRepository offerRepository;
    private final ProductRepository productRepository;
    private final UserRepository userRepository;

    public PromotionOfferService(
            PromotionOfferRepository offerRepository,
            ProductRepository productRepository,
            UserRepository userRepository) {
        this.offerRepository = offerRepository;
        this.productRepository = productRepository;
        this.userRepository = userRepository;
    }

    @Transactional
    public PromotionOfferResponse create(PromotionOfferCreateRequest request) {
        Integer tenantId = requireTenantId();
        User user = requireCurrentUser(tenantId, true);
        if (request == null || request.productId() == null) {
            throw badRequest("Choose a product for this offer.");
        }
        Product product = productRepository.findByIdAndTenantId(request.productId(), tenantId.longValue())
                .orElseThrow(() -> badRequest("Product not found for this store."));
        BigDecimal originalPrice = currency(product.getPrice());
        if (originalPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw badRequest("The product must have a valid selling price.");
        }

        PromotionOffer.DiscountType type = parseDiscountType(request.discountType());
        BigDecimal discountValue = request.discountValue() == null
                ? BigDecimal.ZERO : currency(request.discountValue());
        DiscountAmounts amounts = calculateDiscount(originalPrice, type, discountValue);
        LocalDate today = LocalDate.now(BUSINESS_TIME_ZONE);
        if (request.startsOn() == null || request.endsOn() == null) {
            throw badRequest("Choose both offer dates.");
        }
        if (request.startsOn().isBefore(today) || request.endsOn().isBefore(request.startsOn())) {
            throw badRequest("Offer dates must be valid and cannot start in the past.");
        }
        if (request.maxRedemptions() != null && request.maxRedemptions() <= 0) {
            throw badRequest("Maximum redemptions must be a positive number.");
        }

        PromotionOffer offer = new PromotionOffer();
        offer.setTenantId(tenantId);
        offer.setProductId(product.getId());
        offer.setProductName(product.getName());
        offer.setName(normalizeName(request.name(), product.getName()));
        offer.setDiscountType(type);
        offer.setDiscountValue(discountValue);
        offer.setOriginalPrice(originalPrice);
        offer.setStartsOn(request.startsOn());
        offer.setEndsOn(request.endsOn());
        offer.setMaxRedemptions(request.maxRedemptions());
        offer.setCreatedBy(user.getId());

        String code = generateUniqueCode(tenantId);
        offer.setCode(code);
        offer.setNormalizedCode(normalizeCode(code));
        return toResponse(offerRepository.save(offer), product);
    }

    @Transactional(readOnly = true)
    public Page<PromotionOfferResponse> list(int page, int size) {
        Integer tenantId = requireTenantId();
        requireCurrentUser(tenantId, true);
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? 50 : Math.min(size, MAX_PAGE_SIZE);
        return offerRepository.findByTenantId(
                        tenantId,
                        PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "createdAt")))
                .map(offer -> toResponse(offer, null));
    }

    @Transactional
    public PromotionOfferResponse deactivate(Long offerId) {
        Integer tenantId = requireTenantId();
        requireCurrentUser(tenantId, true);
        PromotionOffer offer = offerRepository.findByTenantAndIdForUpdate(tenantId, offerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Offer not found."));
        offer.setActive(false);
        return toResponse(offer, null);
    }

    @Transactional(readOnly = true)
    public PromotionOfferResponse validateCode(String code) {
        Integer tenantId = requireTenantId();
        requireCurrentUser(tenantId, false);
        PromotionOffer offer = offerRepository.findByTenantIdAndNormalizedCode(
                        tenantId, normalizeCode(code))
                .orElseThrow(() -> badRequest("This promo code is not valid for this store."));
        ensureRedeemable(offer);
        if (offer.getProductId() == null) {
            throw badRequest("The product for this promo code is no longer available.");
        }
        Product product = productRepository.findByIdAndTenantId(
                        offer.getProductId(), tenantId.longValue())
                .orElseThrow(() -> badRequest("The product for this promo code is no longer available."));
        ensureOriginalPriceUnchanged(offer, product);
        return toResponse(offer, product);
    }

    @Transactional
    public AppliedOffer reserveForInvoice(Long tenantId, String code, Collection<Long> productIds) {
        if (code == null || code.isBlank()) return null;
        int scopedTenantId = Math.toIntExact(tenantId);
        PromotionOffer offer = offerRepository.findByTenantAndCodeForUpdate(
                        scopedTenantId, normalizeCode(code))
                .orElseThrow(() -> badRequest("This promo code is not valid for this store."));
        ensureRedeemable(offer);
        if (offer.getProductId() == null) {
            throw badRequest("The product for this promo code is no longer available.");
        }
        long matchingProducts = productIds.stream()
                .filter(productId -> offer.getProductId().equals(productId))
                .count();
        if (matchingProducts != 1) {
            throw badRequest("Add the eligible product to the bill once before applying this promo code.");
        }
        Product product = productRepository.findByIdAndTenantIdForUpdate(
                        offer.getProductId(), tenantId)
                .orElseThrow(() -> badRequest("The product for this promo code is no longer available."));
        ensureOriginalPriceUnchanged(offer, product);
        DiscountAmounts amounts = calculateDiscount(
                offer.getOriginalPrice(), offer.getDiscountType(), offer.getDiscountValue());
        offer.setRedemptionCount(offer.getRedemptionCount() + 1);
        return new AppliedOffer(
                offer.getId(),
                offer.getCode(),
                offer.getProductId(),
                amounts.originalPrice(),
                amounts.discountAmount(),
                amounts.offerPrice());
    }

    private void ensureRedeemable(PromotionOffer offer) {
        LocalDate today = LocalDate.now(BUSINESS_TIME_ZONE);
        if (!offer.isActive()
                || today.isBefore(offer.getStartsOn())
                || today.isAfter(offer.getEndsOn())) {
            throw badRequest("This promo code is not currently active.");
        }
        if (offer.getMaxRedemptions() != null
                && offer.getRedemptionCount() >= offer.getMaxRedemptions()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This promo code has reached its usage limit.");
        }
    }

    private void ensureOriginalPriceUnchanged(PromotionOffer offer, Product product) {
        BigDecimal currentPrice = product.getPrice() == null ? BigDecimal.ZERO : currency(product.getPrice());
        if (currentPrice.compareTo(currency(offer.getOriginalPrice())) != 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "The product price changed after this offer was created. Create a new offer.");
        }
    }

    private PromotionOfferResponse toResponse(PromotionOffer offer, Product product) {
        BigDecimal originalPrice = currency(offer.getOriginalPrice());
        DiscountAmounts amounts = calculateDiscount(
                originalPrice, offer.getDiscountType(), offer.getDiscountValue());
        return new PromotionOfferResponse(
                offer.getId(),
                offer.getName(),
                offer.getCode(),
                offer.getProductId(),
                product == null ? offer.getProductName() : product.getName(),
                offer.getDiscountType().name(),
                currency(offer.getDiscountValue()),
                originalPrice,
                amounts.discountAmount(),
                amounts.offerPrice(),
                offer.getStartsOn(),
                offer.getEndsOn(),
                offer.getMaxRedemptions(),
                offer.getRedemptionCount(),
                offer.isActive(),
                offer.getCreatedAt());
    }

    private String generateUniqueCode(Integer tenantId) {
        for (int attempt = 0; attempt < 5; attempt++) {
            StringBuilder suffix = new StringBuilder(8);
            for (int index = 0; index < 8; index++) {
                suffix.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
            }
            String code = "IBSAVE-" + suffix;
            if (!offerRepository.existsByTenantIdAndNormalizedCode(tenantId, normalizeCode(code))) {
                return code;
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "A unique promo code could not be generated. Try again.");
    }

    private User requireCurrentUser(Integer tenantId, boolean requireOfferManagement) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || "anonymousUser".equals(authentication.getPrincipal())) {
            throw new AccessDeniedException("Authenticated user is required.");
        }
        String login = authentication.getName();
        User user = userRepository.findByEmail(login)
                .or(() -> userRepository.findByUsername(login))
                .orElseThrow(() -> new AccessDeniedException("Authenticated user is required."));
        if (user.getTenant() == null || user.getTenant().getId() != tenantId
                || user.isDisabled()) {
            throw new AccessDeniedException("Access denied.");
        }
        if (requireOfferManagement && !UserRolePolicy.canManageBilling(user.getRole())) {
            throw new AccessDeniedException("Your role cannot manage promotional offers.");
        }
        return user;
    }

    private Integer requireTenantId() {
        Long tenantId = TenantContext.getCurrentTenant();
        if (tenantId == null) throw new AccessDeniedException("Access denied.");
        return Math.toIntExact(tenantId);
    }

    private static PromotionOffer.DiscountType parseDiscountType(String value) {
        if ("PERCENTAGE".equalsIgnoreCase(value) || "PERCENT".equalsIgnoreCase(value)) {
            return PromotionOffer.DiscountType.PERCENTAGE;
        }
        if ("FIXED_AMOUNT".equalsIgnoreCase(value) || "AMOUNT".equalsIgnoreCase(value)) {
            return PromotionOffer.DiscountType.FIXED_AMOUNT;
        }
        throw badRequest("Choose percentage or fixed-amount discount.");
    }

    private static String normalizeName(String name, String productName) {
        String normalized = name == null ? "" : name.trim();
        if (normalized.isEmpty()) normalized = productName + " offer";
        if (normalized.length() > 128) throw badRequest("Offer name must be 128 characters or fewer.");
        return normalized;
    }

    private static String normalizeCode(String code) {
        String normalized = code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
        if (!normalized.matches("[A-Z0-9-]{5,32}")) {
            throw badRequest("Enter a valid promo code.");
        }
        return normalized;
    }

    private static DiscountAmounts calculateDiscount(
            BigDecimal originalPrice,
            PromotionOffer.DiscountType type,
            BigDecimal discountValue) {
        BigDecimal original = currency(originalPrice);
        BigDecimal value = currency(discountValue);
        if (value.compareTo(BigDecimal.ZERO) <= 0) throw badRequest("Discount must be greater than zero.");
        BigDecimal discount;
        if (type == PromotionOffer.DiscountType.PERCENTAGE) {
            if (value.compareTo(BigDecimal.valueOf(100)) >= 0) {
                throw badRequest("Percentage discount must be less than 100%.");
            }
            discount = original.multiply(value).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        } else {
            discount = value;
        }
        BigDecimal offerPrice = original.subtract(discount).setScale(2, RoundingMode.HALF_UP);
        if (discount.compareTo(new BigDecimal("0.01")) < 0
                || offerPrice.compareTo(new BigDecimal("0.01")) < 0) {
            throw badRequest("Discount must leave at least ₹0.01 payable.");
        }
        return new DiscountAmounts(original, discount, offerPrice);
    }

    private static BigDecimal currency(BigDecimal amount) {
        return amount == null ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : amount.setScale(2, RoundingMode.HALF_UP);
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public record AppliedOffer(
            Long id,
            String code,
            Long productId,
            BigDecimal originalPrice,
            BigDecimal discountAmount,
            BigDecimal offerPrice) {
    }

    private record DiscountAmounts(
            BigDecimal originalPrice,
            BigDecimal discountAmount,
            BigDecimal offerPrice) {
    }
}
