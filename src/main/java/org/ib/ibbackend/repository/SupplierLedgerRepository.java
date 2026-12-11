package org.ib.ibbackend.repository;

import org.ib.ibbackend.dto.SupplierLedgerOption;
import org.ib.ibbackend.dto.SupplierLedgerResponse;
import org.ib.ibbackend.dto.SupplierLedgerRow;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterUtils;
import org.springframework.jdbc.core.namedparam.ParsedSql;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

@Repository
public class SupplierLedgerRepository {
    private static final String SUPPLIER_ROWS = """
            WITH supplier_rows AS (
                SELECT 'RETAIL:' || e.supplier_id::text AS supplier_key,
                       'RETAIL' AS supplier_type,
                       s.id AS supplier_id,
                       s.name AS supplier_name,
                       'RETAIL:' || e.id::text AS entry_id,
                       e.entry_type,
                       e.transaction_date,
                       e.balance_delta,
                       e.description,
                       e.source_type,
                       e.source_id,
                       1 AS source_order,
                       e.id AS sort_id
                FROM retail_supplier_ledger_entries e
                JOIN retail_suppliers s
                  ON s.id = e.supplier_id AND s.tenant_id = e.tenant_id
                WHERE e.tenant_id = :tenantId AND :includeRetail = TRUE

                UNION ALL

                SELECT 'PHARMACY:' || s.id::text,
                       'PHARMACY',
                       s.id,
                       s.name,
                       'PHARMACY_BILL:' || o.id::text,
                       'SUPPLIER_BILL',
                       COALESCE(o.invoice_date, (o.created_at AT TIME ZONE 'Asia/Kolkata')::date),
                       o.invoice_amount,
                       'Supplier bill ' || COALESCE(NULLIF(BTRIM(o.supplier_invoice_number), ''),
                                                    o.purchase_order_number),
                       'PURCHASE_ORDER',
                       o.id,
                       2,
                       o.id
                FROM pharmacy_purchase_orders o
                JOIN pharmacy_suppliers s
                  ON s.id = o.supplier_id AND s.tenant_id = o.tenant_id
                WHERE o.tenant_id = :tenantId
                  AND :includePharmacy = TRUE
                  AND o.invoice_amount IS NOT NULL

                UNION ALL

                SELECT 'PHARMACY:' || s.id::text,
                       'PHARMACY',
                       s.id,
                       s.name,
                       'PHARMACY_PAYMENT:' || p.id::text,
                       'PAYMENT',
                       (p.paid_at AT TIME ZONE 'Asia/Kolkata')::date,
                       -p.amount,
                       'Payment for purchase order ' || o.purchase_order_number,
                       'PAYMENT',
                       p.id,
                       3,
                       p.id
                FROM pharmacy_supplier_payments p
                JOIN pharmacy_purchase_orders o
                  ON o.id = p.purchase_order_id AND o.tenant_id = p.tenant_id
                JOIN pharmacy_suppliers s
                  ON s.id = o.supplier_id AND s.tenant_id = o.tenant_id
                WHERE p.tenant_id = :tenantId AND :includePharmacy = TRUE

                UNION ALL

                SELECT 'PHARMACY:' || s.id::text,
                       'PHARMACY',
                       s.id,
                       s.name,
                       'PHARMACY_RETURN:' || r.id::text,
                       'SUPPLIER_RETURN',
                       (r.created_at AT TIME ZONE 'Asia/Kolkata')::date,
                       -SUM(i.credit_amount),
                       'Supplier credit note ' || r.credit_note_number,
                       'SUPPLIER_RETURN',
                       r.id,
                       4,
                       r.id
                FROM pharmacy_supplier_returns r
                JOIN pharmacy_purchase_orders o
                  ON o.id = r.purchase_order_id AND o.tenant_id = r.tenant_id
                JOIN pharmacy_suppliers s
                  ON s.id = o.supplier_id AND s.tenant_id = o.tenant_id
                JOIN pharmacy_supplier_return_items i ON i.supplier_return_id = r.id
                WHERE r.tenant_id = :tenantId AND :includePharmacy = TRUE
                GROUP BY s.id, s.name, r.id, r.created_at, r.credit_note_number
            )
            """;

    private static final String MATCH_FILTER = """
            (CAST(:searchPattern AS text) IS NULL
             OR LOWER(COALESCE(r.supplier_name, '')) LIKE :searchPattern
             OR LOWER(COALESCE(r.description, '')) LIKE :searchPattern
             OR LOWER(COALESCE(r.entry_type, '')) LIKE :searchPattern
             OR LOWER(COALESCE(r.source_type, '')) LIKE :searchPattern)
            AND (CAST(:supplierKey AS text) IS NULL OR r.supplier_key = :supplierKey)
            AND (CAST(:fromDate AS date) IS NULL OR r.transaction_date >= :fromDate)
            AND (CAST(:toDate AS date) IS NULL OR r.transaction_date <= :toDate)
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public SupplierLedgerRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<SupplierLedgerRow> findPage(
            Integer tenantId, boolean includeRetail, boolean includePharmacy,
            String search, String supplierKey, java.time.LocalDate from, java.time.LocalDate to,
            long offset, int limit) {
        String sql = SUPPLIER_ROWS + """
                , matching_rows AS (
                    SELECT r.* FROM supplier_rows r WHERE %s
                ),
                relevant_suppliers AS (
                    SELECT DISTINCT supplier_key FROM matching_rows
                ),
                balances AS (
                    SELECT r.*,
                           SUM(r.balance_delta) OVER (
                               PARTITION BY r.supplier_key
                               ORDER BY r.transaction_date ASC, r.source_order ASC,
                                        r.sort_id ASC, r.entry_id ASC
                               ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                           ) AS closing_balance
                    FROM supplier_rows r
                    JOIN relevant_suppliers s USING (supplier_key)
                )
                SELECT r.entry_id, r.supplier_key, r.supplier_type, r.supplier_id, r.supplier_name,
                       r.entry_type, r.transaction_date, r.balance_delta, r.description,
                       r.source_type, r.source_id, r.closing_balance - r.balance_delta AS opening_balance,
                       r.closing_balance
                FROM balances r
                WHERE %s
                ORDER BY r.transaction_date DESC, r.source_order ASC, r.sort_id DESC, r.entry_id DESC
                LIMIT :limit OFFSET :offset
                """.formatted(MATCH_FILTER, MATCH_FILTER);
        MapSqlParameterSource parameters = filterParameters(
                tenantId, includeRetail, includePharmacy, search, supplierKey, from, to)
                .addValue("limit", limit)
                .addValue("offset", offset);
        return jdbc.query(sql, parameters, this::mapRow);
    }

    public long countMatching(
            Integer tenantId, boolean includeRetail, boolean includePharmacy,
            String search, String supplierKey, java.time.LocalDate from, java.time.LocalDate to) {
        String sql = SUPPLIER_ROWS + """
                , matching_rows AS (
                    SELECT r.* FROM supplier_rows r WHERE %s
                )
                SELECT COUNT(*) FROM matching_rows
                """.formatted(MATCH_FILTER);
        Long count = jdbc.queryForObject(sql,
                filterParameters(tenantId, includeRetail, includePharmacy, search, supplierKey, from, to),
                Long.class);
        return count == null ? 0 : count;
    }

    public SupplierLedgerResponse.Summary summarize(
            Integer tenantId, boolean includeRetail, boolean includePharmacy,
            String search, String supplierKey, java.time.LocalDate from, java.time.LocalDate to) {
        String sql = SUPPLIER_ROWS + """
                , matching_rows AS (
                    SELECT r.* FROM supplier_rows r WHERE %s
                ),
                relevant_suppliers AS (
                    SELECT DISTINCT supplier_key FROM matching_rows
                ),
                filtered_totals AS (
                    SELECT COALESCE(SUM(CASE WHEN entry_type = 'SUPPLIER_BILL'
                                             THEN balance_delta ELSE 0 END), 0) AS billed,
                           COALESCE(SUM(CASE WHEN entry_type = 'PAYMENT'
                                             THEN -balance_delta ELSE 0 END), 0) AS paid,
                           COALESCE(SUM(CASE WHEN entry_type = 'SUPPLIER_RETURN'
                                             THEN -balance_delta ELSE 0 END), 0) AS supplier_credits,
                           COALESCE(SUM(CASE WHEN entry_type = 'OPENING_BALANCE'
                                             THEN balance_delta ELSE 0 END), 0) AS opening_balance,
                           COUNT(DISTINCT supplier_key) AS supplier_count
                    FROM matching_rows
                ),
                current_balance AS (
                    SELECT COALESCE(SUM(r.balance_delta), 0) AS balance
                    FROM supplier_rows r
                    JOIN relevant_suppliers s USING (supplier_key)
                )
                SELECT f.billed, f.paid, f.supplier_credits, f.opening_balance,
                       b.balance, f.supplier_count
                FROM filtered_totals f CROSS JOIN current_balance b
                """.formatted(MATCH_FILTER);
        MapSqlParameterSource parameters = filterParameters(
                tenantId, includeRetail, includePharmacy, search, supplierKey, from, to);
        return jdbc.queryForObject(sql, parameters, (rs, rowNum) -> {
            BigDecimal balance = money(rs, "balance");
            return new SupplierLedgerResponse.Summary(
                    money(rs, "billed"),
                    money(rs, "paid"),
                    money(rs, "supplier_credits"),
                    money(rs, "opening_balance"),
                    balance,
                    balance.max(BigDecimal.ZERO),
                    balance.negate().max(BigDecimal.ZERO),
                    rs.getLong("supplier_count"));
        });
    }

    public List<SupplierLedgerOption> findSupplierOptions(
            Integer tenantId, boolean includeRetail, boolean includePharmacy) {
        String sql = """
                SELECT supplier_key, supplier_type, supplier_id, supplier_name
                FROM (
                    SELECT 'RETAIL:' || id::text AS supplier_key, 'RETAIL' AS supplier_type,
                           id AS supplier_id, name AS supplier_name
                    FROM retail_suppliers
                    WHERE tenant_id = :tenantId AND :includeRetail = TRUE
                    UNION ALL
                    SELECT 'PHARMACY:' || id::text, 'PHARMACY', id, name
                    FROM pharmacy_suppliers
                    WHERE tenant_id = :tenantId AND :includePharmacy = TRUE
                ) suppliers
                ORDER BY LOWER(COALESCE(supplier_name, '')), supplier_type, supplier_id
                """;
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("includeRetail", includeRetail)
                .addValue("includePharmacy", includePharmacy);
        return jdbc.query(sql, parameters, (rs, rowNum) -> new SupplierLedgerOption(
                rs.getString("supplier_key"),
                rs.getString("supplier_type"),
                rs.getLong("supplier_id"),
                rs.getString("supplier_name")));
    }

    public void streamMatchingRows(
            Integer tenantId, boolean includeRetail, boolean includePharmacy,
            String search, String supplierKey, java.time.LocalDate from, java.time.LocalDate to,
            Consumer<SupplierLedgerRow> consumer) {
        String sql = SUPPLIER_ROWS + """
                , matching_rows AS (
                    SELECT r.* FROM supplier_rows r WHERE %s
                ),
                relevant_suppliers AS (
                    SELECT DISTINCT supplier_key FROM matching_rows
                ),
                balances AS (
                    SELECT r.*,
                           SUM(r.balance_delta) OVER (
                               PARTITION BY r.supplier_key
                               ORDER BY r.transaction_date ASC, r.source_order ASC,
                                        r.sort_id ASC, r.entry_id ASC
                               ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                           ) AS closing_balance
                    FROM supplier_rows r
                    JOIN relevant_suppliers s USING (supplier_key)
                )
                SELECT r.entry_id, r.supplier_key, r.supplier_type, r.supplier_id, r.supplier_name,
                       r.entry_type, r.transaction_date, r.balance_delta, r.description,
                       r.source_type, r.source_id, r.closing_balance - r.balance_delta AS opening_balance,
                       r.closing_balance
                FROM balances r
                WHERE %s
                ORDER BY r.transaction_date DESC, r.source_order ASC, r.sort_id DESC, r.entry_id DESC
                """.formatted(MATCH_FILTER, MATCH_FILTER);
        MapSqlParameterSource parameters = filterParameters(
                tenantId, includeRetail, includePharmacy, search, supplierKey, from, to);
        ParsedSql parsedSql = NamedParameterUtils.parseSqlStatement(sql);
        String expandedSql = NamedParameterUtils.substituteNamedParameters(parsedSql, parameters);
        Object[] values = NamedParameterUtils.buildValueArray(parsedSql, parameters, null);
        jdbc.getJdbcTemplate().query(connection -> {
            PreparedStatement statement = connection.prepareStatement(expandedSql);
            statement.setFetchSize(500);
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1, values[i]);
            }
            return statement;
        }, rs -> {
            try {
                consumer.accept(mapRow(rs, 0));
            } catch (SQLException exception) {
                throw new IllegalStateException("Could not read supplier ledger export row", exception);
            }
        });
    }

    private MapSqlParameterSource filterParameters(
            Integer tenantId, boolean includeRetail, boolean includePharmacy,
            String search, String supplierKey, java.time.LocalDate from, java.time.LocalDate to) {
        String normalizedSearch = search == null || search.isBlank()
                ? null
                : "%" + escapeLike(search.trim()).toLowerCase(Locale.ROOT) + "%";
        return new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("includeRetail", includeRetail)
                .addValue("includePharmacy", includePharmacy)
                .addValue("searchPattern", normalizedSearch)
                .addValue("supplierKey", supplierKey)
                .addValue("fromDate", from)
                .addValue("toDate", to);
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private SupplierLedgerRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        Date transactionDate = rs.getDate("transaction_date");
        return new SupplierLedgerRow(
                rs.getString("entry_id"),
                rs.getString("supplier_key"),
                rs.getString("supplier_type"),
                rs.getLong("supplier_id"),
                rs.getString("supplier_name"),
                rs.getString("entry_type"),
                transactionDate == null ? null : transactionDate.toLocalDate(),
                money(rs, "balance_delta"),
                rs.getString("description"),
                rs.getString("source_type"),
                rs.getLong("source_id"),
                money(rs, "opening_balance"),
                money(rs, "closing_balance"));
    }

    private BigDecimal money(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? BigDecimal.ZERO : value;
    }
}
