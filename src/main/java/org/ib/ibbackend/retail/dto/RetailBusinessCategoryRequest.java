package org.ib.ibbackend.retail.dto;

import jakarta.validation.constraints.NotNull;
import org.ib.ibbackend.retail.entity.RetailBusinessCategory;

public record RetailBusinessCategoryRequest(@NotNull RetailBusinessCategory businessCategory) {
}
