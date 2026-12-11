package org.ib.ibbackend.retail.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record RetailPurchaseReceiveRequest(
        @Size(max = 120) String supplierDeliveryReference,
        @NotEmpty List<@Valid Item> items
) {
    public record Item(
            @NotNull @Positive Long purchaseOrderItemId,
            @NotNull @Positive Integer quantity
    ) {
    }
}
