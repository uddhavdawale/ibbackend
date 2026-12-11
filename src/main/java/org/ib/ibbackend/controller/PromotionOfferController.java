package org.ib.ibbackend.controller;

import org.ib.ibbackend.dto.PromotionCodeRequest;
import org.ib.ibbackend.dto.PromotionOfferCreateRequest;
import org.ib.ibbackend.dto.PromotionOfferResponse;
import org.ib.ibbackend.service.PromotionOfferService;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/offers")
public class PromotionOfferController {
    private final PromotionOfferService offerService;

    public PromotionOfferController(PromotionOfferService offerService) {
        this.offerService = offerService;
    }

    @GetMapping
    public Page<PromotionOfferResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        return offerService.list(page, size);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PromotionOfferResponse create(@RequestBody PromotionOfferCreateRequest request) {
        return offerService.create(request);
    }

    @PostMapping("/validate")
    public PromotionOfferResponse validate(@RequestBody PromotionCodeRequest request) {
        return offerService.validateCode(request == null ? null : request.code());
    }

    @PostMapping("/{offerId}/deactivate")
    public PromotionOfferResponse deactivate(@PathVariable Long offerId) {
        return offerService.deactivate(offerId);
    }
}
