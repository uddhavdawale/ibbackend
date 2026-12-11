package org.ib.ibbackend.repository;

import org.ib.ibbackend.entity.InventoryMovement;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;

@Repository
public interface InventoryMovementRepository extends JpaRepository<InventoryMovement, Long> {

    @Query(value = """
            select movement
            from InventoryMovement movement
            join fetch movement.product product
            where movement.tenant.id = :tenantId
              and (:productId is null or product.id = :productId)
              and (:movementType is null or movement.movementType = :movementType)
              and (:referenceType is null or movement.referenceType = :referenceType)
              and (:referenceId is null or movement.referenceId = :referenceId)
              and movement.createdAt >= :from
              and movement.createdAt <= :to
            order by movement.createdAt desc, movement.id desc
            """,
            countQuery = """
                    select count(movement)
                    from InventoryMovement movement
                    where movement.tenant.id = :tenantId
                      and (:productId is null or movement.product.id = :productId)
                      and (:movementType is null or movement.movementType = :movementType)
                      and (:referenceType is null or movement.referenceType = :referenceType)
                      and (:referenceId is null or movement.referenceId = :referenceId)
                      and movement.createdAt >= :from
                      and movement.createdAt <= :to
                    """)
    Page<InventoryMovement> findRetailHistory(
            @Param("tenantId") Long tenantId,
            @Param("productId") Long productId,
            @Param("movementType") InventoryMovement.MovementType movementType,
            @Param("referenceType") String referenceType,
            @Param("referenceId") String referenceId,
            @Param("from") Instant from,
            @Param("to") Instant to,
            Pageable pageable);
}
