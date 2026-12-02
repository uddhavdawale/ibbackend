package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.NotBlank;

public record StoreTypeRequest(@NotBlank String storeType) {
}
