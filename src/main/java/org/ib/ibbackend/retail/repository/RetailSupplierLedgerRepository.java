package org.ib.ibbackend.retail.repository;

import org.ib.ibbackend.retail.entity.RetailSupplierLedgerEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;

public interface RetailSupplierLedgerRepository extends JpaRepository<RetailSupplierLedgerEntry, Long> {
    @Query("select coalesce(sum(e.balanceDelta), 0) from RetailSupplierLedgerEntry e " +
            "where e.tenant.id = :tenantId and e.supplier.id = :supplierId")
    BigDecimal sumBalanceBySupplier(@Param("tenantId") Long tenantId, @Param("supplierId") Long supplierId);

    @Query(value = """
            SELECT id AS "id",
                   entry_type AS "entryType",
                   transaction_date AS "transactionDate",
                   balance_delta AS "balanceDelta",
                   description AS "description",
                   source_type AS "sourceType",
                   source_id AS "sourceId",
                   SUM(balance_delta) OVER (
                       ORDER BY transaction_date ASC, id ASC
                       ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                   ) AS "runningBalance"
            FROM retail_supplier_ledger_entries
            WHERE tenant_id = :tenantId AND supplier_id = :supplierId
            ORDER BY transaction_date DESC, id DESC
            """,
            countQuery = """
            SELECT COUNT(*)
            FROM retail_supplier_ledger_entries
            WHERE tenant_id = :tenantId AND supplier_id = :supplierId
            """,
            nativeQuery = true)
    Page<RetailSupplierLedgerRow> findLedger(
            @Param("tenantId") Long tenantId,
            @Param("supplierId") Long supplierId,
            Pageable pageable);

    interface RetailSupplierLedgerRow {
        Long getId();
        String getEntryType();
        LocalDate getTransactionDate();
        BigDecimal getBalanceDelta();
        String getDescription();
        String getSourceType();
        Long getSourceId();
        BigDecimal getRunningBalance();
    }
}
