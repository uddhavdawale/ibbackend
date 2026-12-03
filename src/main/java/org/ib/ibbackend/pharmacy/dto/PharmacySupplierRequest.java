package org.ib.ibbackend.pharmacy.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PharmacySupplierRequest(
        @NotBlank @Size(max = 160) String name,
        @Size(max = 120) String contactName,
        @Size(max = 32) String phone,
        @Email @Size(max = 255) String email,
        @Size(max = 15) String gstin,
        @Size(max = 500) String address,
        Boolean active
) {
}
