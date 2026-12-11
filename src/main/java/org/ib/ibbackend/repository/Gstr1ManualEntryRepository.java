package org.ib.ibbackend.repository;

import org.ib.ibbackend.entity.Gstr1ManualEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface Gstr1ManualEntryRepository extends JpaRepository<Gstr1ManualEntry, Long> {
    List<Gstr1ManualEntry> findByTenant_IdAndReturnPeriodOrderBySectionKeyAscIdAsc(
            int tenantId,
            String returnPeriod);

    Optional<Gstr1ManualEntry> findByIdAndTenant_Id(Long id, int tenantId);
}
