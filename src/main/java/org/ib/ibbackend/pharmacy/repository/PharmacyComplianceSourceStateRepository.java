package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacyComplianceSourceState;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PharmacyComplianceSourceStateRepository
        extends JpaRepository<PharmacyComplianceSourceState, String> {
}
