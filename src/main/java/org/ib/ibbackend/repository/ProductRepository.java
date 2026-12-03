package org.ib.ibbackend.repository;

import org.ib.ibbackend.entity.Product;
import org.ib.ibbackend.pharmacy.repository.PharmacyReplenishmentCandidate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

@Repository
public interface ProductRepository extends JpaRepository<Product,Long> {
    Page<Product> findAll(Pageable pageable);
    Page<Product> findByNameContainingIgnoreCaseOrSkuContainingIgnoreCase(
            String name, String sku, Pageable pageable);

    Optional<Product> findBySku(String sku);
    Optional<Product> findBySkuAndTenantId(String sku, Long tenantId);
    List<Product> findAllBySkuAndTenantId(String sku, Long tenantId);
    List<Product> findAllBySku(String sku);
    Optional<Product> findBySkuAndPoNumber(String sku, String poNumber);
    Optional<Product> findBySkuAndPoNumberAndTenantId(String sku, String poNumber, Long tenantId);
    boolean existsBySku(String sku);
    boolean existsBySkuAndTenantId(String sku, Long tenantId);
    boolean existsBySkuAndPoNumber(String sku, String poNumber);
    boolean existsBySkuAndPoNumberAndTenantId(String sku, String poNumber, Long tenantId);
    boolean existsBySkuAndTenantIdAndIdNot(String sku, Long tenantId, Long id);
    boolean existsBySkuAndPoNumberAndTenantIdAndIdNot(String sku, String poNumber, Long tenantId, Long id);

    Page<Product> findByTenantId(Long tenantId, Pageable pageable);

    @Query(value = """
            SELECT p.id AS "productId",
                   p.name AS "productName",
                   p.sku AS "sku",
                   p.min_stock AS "minimumStock",
                   COALESCE(p.quantity, 0) AS "productQuantity",
                   COALESCE(SUM(b.available_quantity), 0) AS "batchQuantity",
                   COALESCE(SUM(CASE
                       WHEN b.available_quantity > 0
                        AND b.saleable = TRUE
                        AND (b.expiry_date IS NULL OR b.expiry_date >= :today)
                       THEN b.available_quantity ELSE 0 END), 0) AS "saleableQuantity"
            FROM products p
            LEFT JOIN pharmacy_batches b
              ON b.tenant_id = p.tenant_id AND b.product_id = p.id
            WHERE p.tenant_id = :tenantId
              AND p.min_stock IS NOT NULL AND p.min_stock > 0
            GROUP BY p.id, p.name, p.sku, p.min_stock, p.quantity
            HAVING COALESCE(SUM(CASE
                       WHEN b.available_quantity > 0
                        AND b.saleable = TRUE
                        AND (b.expiry_date IS NULL OR b.expiry_date >= :today)
                       THEN b.available_quantity ELSE 0 END), 0) < p.min_stock
            ORDER BY p.min_stock - COALESCE(SUM(CASE
                       WHEN b.available_quantity > 0
                        AND b.saleable = TRUE
                        AND (b.expiry_date IS NULL OR b.expiry_date >= :today)
                       THEN b.available_quantity ELSE 0 END), 0) DESC,
                     p.name ASC, p.id ASC
            """, countQuery = """
            SELECT COUNT(*) FROM (
                SELECT p.id
                FROM products p
                LEFT JOIN pharmacy_batches b
                  ON b.tenant_id = p.tenant_id AND b.product_id = p.id
                WHERE p.tenant_id = :tenantId
                  AND p.min_stock IS NOT NULL AND p.min_stock > 0
                GROUP BY p.id, p.min_stock
                HAVING COALESCE(SUM(CASE
                           WHEN b.available_quantity > 0
                            AND b.saleable = TRUE
                            AND (b.expiry_date IS NULL OR b.expiry_date >= :today)
                           THEN b.available_quantity ELSE 0 END), 0) < p.min_stock
            ) candidates
            """, nativeQuery = true)
    Page<PharmacyReplenishmentCandidate> findPharmacyReplenishmentCandidates(
            @Param("tenantId") Long tenantId,
            @Param("today") LocalDate today,
            Pageable pageable);

    @Query(value = """
            WITH batch_totals AS (
                SELECT b.product_id,
                       COALESCE(SUM(b.available_quantity), 0)::BIGINT AS "batchQuantity",
                       COALESCE(SUM(CASE
                           WHEN b.available_quantity > 0 AND b.saleable = TRUE
                            AND (b.expiry_date IS NULL OR b.expiry_date >= :today)
                           THEN b.available_quantity ELSE 0 END), 0)::BIGINT AS "saleableQuantity"
                FROM pharmacy_batches b
                WHERE b.tenant_id = :tenantId
                GROUP BY b.product_id
            ),
            sales_totals AS (
                SELECT m.product_id, COALESCE(SUM(-m.delta_quantity), 0)::BIGINT AS "unitsSold"
                FROM pharmacy_batch_movements m
                WHERE m.tenant_id = :tenantId AND m.movement_type = 'SALE'
                  AND m.delta_quantity < 0 AND m.created_at >= :since
                GROUP BY m.product_id
            ),
            open_orders AS (
                SELECT i.product_id,
                       COALESCE(SUM(i.ordered_quantity - i.received_quantity), 0)::BIGINT AS "openQuantity"
                FROM pharmacy_purchase_order_items i
                JOIN pharmacy_purchase_orders o ON o.id = i.purchase_order_id
                WHERE o.tenant_id = :tenantId
                  AND o.status IN ('ORDERED', 'PARTIALLY_RECEIVED')
                GROUP BY i.product_id
            ),
            candidates AS (
                SELECT p.id AS "productId", p.name AS "productName", p.sku AS "sku",
                       p.min_stock AS "minimumStock", COALESCE(p.quantity, 0)::BIGINT AS "productQuantity",
                       COALESCE(b."batchQuantity", 0)::BIGINT AS "batchQuantity",
                       COALESCE(b."saleableQuantity", 0)::BIGINT AS "saleableQuantity",
                       COALESCE(s."unitsSold", 0)::BIGINT AS "unitsSoldLast30Days",
                       COALESCE(o."openQuantity", 0)::BIGINT AS "openOrderQuantity",
                       GREATEST(p.min_stock,
                           CEIL(COALESCE(s."unitsSold", 0) * :coverageDays / 30.0)::BIGINT) AS "targetStock"
                FROM products p
                LEFT JOIN batch_totals b ON b.product_id = p.id
                LEFT JOIN sales_totals s ON s.product_id = p.id
                LEFT JOIN open_orders o ON o.product_id = p.id
                WHERE p.tenant_id = :tenantId AND p.min_stock IS NOT NULL AND p.min_stock > 0
            )
            SELECT * FROM candidates
            WHERE "targetStock" - "saleableQuantity" - "openOrderQuantity" > 0
            ORDER BY "targetStock" - "saleableQuantity" - "openOrderQuantity" DESC,
                     "productName" ASC, "productId" ASC
            """, countQuery = """
            WITH batch_totals AS (
                SELECT b.product_id,
                       COALESCE(SUM(CASE
                           WHEN b.available_quantity > 0 AND b.saleable = TRUE
                            AND (b.expiry_date IS NULL OR b.expiry_date >= :today)
                           THEN b.available_quantity ELSE 0 END), 0)::BIGINT AS saleable_quantity
                FROM pharmacy_batches b
                WHERE b.tenant_id = :tenantId
                GROUP BY b.product_id
            ),
            sales_totals AS (
                SELECT m.product_id, COALESCE(SUM(-m.delta_quantity), 0)::BIGINT AS units_sold
                FROM pharmacy_batch_movements m
                WHERE m.tenant_id = :tenantId AND m.movement_type = 'SALE'
                  AND m.delta_quantity < 0 AND m.created_at >= :since
                GROUP BY m.product_id
            ),
            open_orders AS (
                SELECT i.product_id,
                       COALESCE(SUM(i.ordered_quantity - i.received_quantity), 0)::BIGINT AS open_quantity
                FROM pharmacy_purchase_order_items i
                JOIN pharmacy_purchase_orders o ON o.id = i.purchase_order_id
                WHERE o.tenant_id = :tenantId
                  AND o.status IN ('ORDERED', 'PARTIALLY_RECEIVED')
                GROUP BY i.product_id
            )
            SELECT COUNT(*)
            FROM products p
            LEFT JOIN batch_totals b ON b.product_id = p.id
            LEFT JOIN sales_totals s ON s.product_id = p.id
            LEFT JOIN open_orders o ON o.product_id = p.id
            WHERE p.tenant_id = :tenantId AND p.min_stock IS NOT NULL AND p.min_stock > 0
              AND COALESCE(b.saleable_quantity, 0) + COALESCE(o.open_quantity, 0)
                  < GREATEST(p.min_stock,
                      CEIL(COALESCE(s.units_sold, 0) * :coverageDays / 30.0)::BIGINT)
            """, nativeQuery = true)
    Page<PharmacyReplenishmentCandidate> findPharmacyReplenishmentForecastCandidates(
            @Param("tenantId") Long tenantId,
            @Param("today") LocalDate today,
            @Param("since") java.time.Instant since,
            @Param("coverageDays") int coverageDays,
            Pageable pageable);
    Optional<Product> findByIdAndTenantId(Long id, Long tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.sku = :sku AND p.tenant.id = :tenantId")
    Optional<Product> findBySkuAndTenantIdForUpdate(@Param("sku") String sku,
                                                    @Param("tenantId") Long tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Product p WHERE p.id = :id AND p.tenant.id = :tenantId")
    Optional<Product> findByIdAndTenantIdForUpdate(@Param("id") Long id, @Param("tenantId") Long tenantId);

    // Count low stock items (qty < minStock)
    @Query("SELECT COUNT(p) FROM Product p WHERE p.quantity < p.minStock")
    long countLowStockItems();

    @Query("SELECT COUNT(p) FROM Product p WHERE p.tenant.id = :tenantId AND p.quantity < p.minStock")
    long countLowStockItemsByTenantId(@Param("tenantId") Long tenantId);

    @Query("SELECT COUNT(p) FROM Product p WHERE p.tenant.id = :tenantId " +
            "AND p.minStock IS NOT NULL AND p.quantity <= p.minStock")
    long countPharmacyLowStockItemsByTenantId(@Param("tenantId") Long tenantId);

    // Find all products with expiry date (for dashboard)
    @Query("SELECT p FROM Product p WHERE p.expiryDate IS NOT NULL")
    List<Product> findAllWithExpiry();

    @Query("SELECT p FROM Product p WHERE p.tenant.id = :tenantId AND p.expiryDate IS NOT NULL")
    List<Product> findAllWithExpiryByTenantId(@Param("tenantId") Long tenantId);

    // ✅ SAFE - Search products
    @Query("SELECT p FROM Product p WHERE " +
            "LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%')) OR " +
            "LOWER(p.sku) LIKE LOWER(CONCAT('%', :search, '%'))")
    Page<Product> findBySearch(@Param("search") String search, Pageable pageable);

    @Query("SELECT p FROM Product p WHERE p.tenant.id = :tenantId AND (LOWER(p.name) LIKE LOWER(CONCAT('%', :search, '%')) OR LOWER(p.sku) LIKE LOWER(CONCAT('%', :search, '%')))")
    Page<Product> findBySearchAndTenantId(@Param("tenantId") Long tenantId,
                                         @Param("search") String search,
                                         Pageable pageable);

    @Query("SELECT COUNT(p) FROM Product p WHERE p.expiryDate IS NOT NULL AND p.expiryDate <= :threshold")
    long countExpiringSoon(@Param("threshold") LocalDate threshold);

    @Query("SELECT COUNT(p) FROM Product p WHERE p.tenant.id = :tenantId AND p.expiryDate IS NOT NULL AND p.expiryDate <= :threshold")
    long countExpiringSoonByTenantId(@Param("tenantId") Long tenantId,
                                    @Param("threshold") LocalDate threshold);

    @Query("SELECT COUNT(p) FROM Product p WHERE p.tenant.id = :tenantId")
    long countByTenantId(@Param("tenantId") Long tenantId);

    @Query(value = """
            SELECT COALESCE(SUM(COALESCE(quantity, 0) * COALESCE(price, 0)), 0)
            FROM products
            WHERE tenant_id = :tenantId
            """, nativeQuery = true)
    BigDecimal getInventoryValueByTenantId(@Param("tenantId") Long tenantId);

    @Query("SELECT p FROM Product p WHERE p.tenant.id = :tenantId")
    Page<Product> findByTenant(@Param("tenantId") Long tenantId, Pageable pageable);

}
