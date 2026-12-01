package org.ib.ibbackend.repository;

import org.ib.ibbackend.dto.SalesLedgerResponse;
import org.ib.ibbackend.dto.SalesLedgerRow;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

@Repository
public class SalesLedgerRepository {
    private static final String SALES_ROWS = """
            WITH sales_rows AS (
                SELECT 'GST' AS bill_type, i.id, i.invoice_no, i.customer_name, i.customer_phone,
                       i.date AS invoice_date, COALESCE(i.grand_total, 0) AS grand_total,
                       COALESCE(i.paid_amount, 0) AS paid_amount, i.payment_method,
                       UPPER(COALESCE(i.status::text, '')) AS invoice_status
                FROM invoices i
                WHERE i.tenant_id = :tenantId
                UNION ALL
                SELECT 'NON_GST' AS bill_type, i.id, i.invoice_no, i.customer_name, i.customer_phone,
                       i.invoice_date, COALESCE(i.grand_total, 0), COALESCE(i.paid_amount, 0),
                       i.payment_method, UPPER(COALESCE(i.status, ''))
                FROM non_gst_invoices i
                WHERE i.tenant_id = :tenantId
            ),
            ledger_rows AS (
                SELECT r.*,
                       CASE
                           WHEN r.invoice_status = 'CANCELLED' THEN 'CANCELLED'
                           WHEN r.grand_total > 0 AND r.paid_amount >= r.grand_total THEN 'PAID'
                           WHEN r.paid_amount > 0 THEN 'PARTIAL'
                           ELSE 'PENDING'
                       END AS payment_status,
                       CASE WHEN r.invoice_status = 'CANCELLED' THEN 0
                            ELSE GREATEST(r.grand_total - r.paid_amount, 0) END AS due_amount
                FROM sales_rows r
            ),
            matching_rows AS (
                SELECT r.*
                FROM ledger_rows r
                WHERE (CAST(:searchPattern AS text) IS NULL
                       OR LOWER(COALESCE(r.customer_name, '')) LIKE :searchPattern ESCAPE '\\'
                       OR LOWER(COALESCE(r.customer_phone, '')) LIKE :searchPattern ESCAPE '\\'
                       OR LOWER(COALESCE(r.invoice_no, '')) LIKE :searchPattern ESCAPE '\\')
                  AND (CAST(:billType AS text) IS NULL OR r.bill_type = :billType)
                  AND (CAST(:paymentStatus AS text) IS NULL OR r.payment_status = :paymentStatus)
                  AND (CAST(:fromDate AS date) IS NULL OR r.invoice_date >= :fromDate)
                  AND (CAST(:toDate AS date) IS NULL OR r.invoice_date <= :toDate)
            )
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public SalesLedgerRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<SalesLedgerRow> findPage(
            Integer tenantId, String search, String billType, String paymentStatus,
            LocalDate from, LocalDate to, long offset, int limit) {
        String sql = SALES_ROWS + """
                SELECT id, bill_type, invoice_no, customer_name, customer_phone, invoice_date,
                       grand_total, paid_amount, due_amount, payment_method, payment_status, invoice_status
                FROM matching_rows
                ORDER BY invoice_date DESC, bill_type ASC, id DESC
                LIMIT :limit OFFSET :offset
                """;
        MapSqlParameterSource parameters = filterParameters(
                tenantId, search, billType, paymentStatus, from, to)
                .addValue("limit", limit)
                .addValue("offset", offset);
        return jdbc.query(sql, parameters, this::mapRow);
    }

    public SalesLedgerResponse.Summary summarize(
            Integer tenantId, String search, String billType, String paymentStatus, LocalDate from, LocalDate to) {
        String sql = SALES_ROWS + """
                SELECT COALESCE(SUM(CASE WHEN invoice_status <> 'CANCELLED' THEN grand_total ELSE 0 END), 0)
                           AS sales_total,
                       COALESCE(SUM(CASE WHEN invoice_status <> 'CANCELLED' THEN paid_amount ELSE 0 END), 0)
                           AS paid_total,
                       COALESCE(SUM(due_amount), 0) AS due_total,
                       COUNT(*) AS invoice_count,
                       COUNT(*) FILTER (WHERE invoice_status = 'CANCELLED') AS cancelled_count
                FROM matching_rows
                """;
        MapSqlParameterSource parameters = filterParameters(
                tenantId, search, billType, paymentStatus, from, to);
        return jdbc.queryForObject(sql, parameters, (rs, rowNum) -> new SalesLedgerResponse.Summary(
                money(rs, "sales_total"),
                money(rs, "paid_total"),
                money(rs, "due_total"),
                rs.getLong("invoice_count"),
                rs.getLong("cancelled_count")));
    }

    private MapSqlParameterSource filterParameters(
            Integer tenantId, String search, String billType, String paymentStatus, LocalDate from, LocalDate to) {
        String searchPattern = search == null || search.isBlank()
                ? null
                : "%" + escapeLike(search.trim()).toLowerCase(Locale.ROOT) + "%";
        return new MapSqlParameterSource()
                .addValue("tenantId", tenantId)
                .addValue("searchPattern", searchPattern)
                .addValue("billType", billType)
                .addValue("paymentStatus", paymentStatus)
                .addValue("fromDate", from)
                .addValue("toDate", to);
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private SalesLedgerRow mapRow(ResultSet rs, int rowNum) throws SQLException {
        Date date = rs.getDate("invoice_date");
        return new SalesLedgerRow(
                rs.getLong("id"),
                rs.getString("bill_type"),
                rs.getString("invoice_no"),
                rs.getString("customer_name"),
                rs.getString("customer_phone"),
                date == null ? null : date.toLocalDate(),
                money(rs, "grand_total"),
                money(rs, "paid_amount"),
                money(rs, "due_amount"),
                rs.getString("payment_method"),
                rs.getString("payment_status"),
                rs.getString("invoice_status"));
    }

    private BigDecimal money(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? BigDecimal.ZERO : value;
    }
}
