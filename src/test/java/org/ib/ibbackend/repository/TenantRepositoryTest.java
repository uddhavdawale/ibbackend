package org.ib.ibbackend.repository;

import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Lock;

import static org.junit.jupiter.api.Assertions.assertNull;

class TenantRepositoryTest {
    @Test
    void inventoryReadDoesNotRequestAPessimisticLock() throws NoSuchMethodException {
        Lock lock = TenantRepository.class
                .getMethod("findByIdForInventoryRead", Long.class)
                .getAnnotation(Lock.class);

        assertNull(lock, "Tenant inventory validation must be usable in read-only transactions");
    }
}
