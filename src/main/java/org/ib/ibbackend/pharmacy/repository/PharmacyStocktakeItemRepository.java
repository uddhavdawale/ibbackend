package org.ib.ibbackend.pharmacy.repository;

import org.ib.ibbackend.pharmacy.entity.PharmacyStocktakeItem;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PharmacyStocktakeItemRepository extends JpaRepository<PharmacyStocktakeItem, Long> {
}
