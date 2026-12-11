package org.ib.ibbackend.service;

import org.ib.ibbackend.dto.SignupRequest;
import org.ib.ibbackend.entity.Tenant;
import org.ib.ibbackend.repository.TenantRepository;
import org.ib.ibbackend.retail.entity.RetailBusinessCategory;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UserProvisioningBusinessCategoryTest {
    @Test
    void ownerSignupStoresDateOfBirth() {
        TenantRepository tenants = mock(TenantRepository.class);
        PasswordSecurityService passwordSecurity = mock(PasswordSecurityService.class);
        when(passwordSecurity.hashNewPassword("password")).thenReturn("hashed-password");
        when(tenants.save(any(Tenant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        UserProvisioningService service = new UserProvisioningService(tenants, passwordSecurity);
        SignupRequest request = signup(null);
        request.setDateOfBirth(LocalDate.of(1990, 1, 1));

        var user = service.provisionUser(request, "owner@example.com", "owner-name", Optional.empty());

        assertEquals(LocalDate.of(1990, 1, 1), user.getDateOfBirth());
    }

    @Test
    void signupStoresRetailBusinessCategoryAndDefaultsLegacyRetailToGeneral() {
        TenantRepository tenants = mock(TenantRepository.class);
        PasswordSecurityService passwordSecurity = mock(PasswordSecurityService.class);
        when(passwordSecurity.hashNewPassword("password")).thenReturn("hashed-password");
        when(tenants.save(any(Tenant.class))).thenAnswer(invocation -> invocation.getArgument(0));
        UserProvisioningService service = new UserProvisioningService(tenants, passwordSecurity);

        SignupRequest clothingSignup = signup("CLOTHING");
        var clothingUser = service.provisionUser(clothingSignup, "clothing@example.com",
                "clothing-owner", Optional.empty());
        assertEquals(RetailBusinessCategory.CLOTHING,
                clothingUser.getTenant().getRetailBusinessCategory());

        SignupRequest generalSignup = signup(null);
        var generalUser = service.provisionUser(generalSignup, "general@example.com",
                "general-owner", Optional.empty());
        assertEquals(RetailBusinessCategory.GENERAL,
                generalUser.getTenant().getRetailBusinessCategory());
    }

    private SignupRequest signup(String category) {
        SignupRequest request = new SignupRequest();
        request.setBusinessName("Example Store");
        request.setEmail("owner@example.com");
        request.setUsername("owner-name");
        request.setPasswordHash("password");
        request.setStoreType("RETAIL");
        request.setBusinessCategory(category);
        return request;
    }
}
