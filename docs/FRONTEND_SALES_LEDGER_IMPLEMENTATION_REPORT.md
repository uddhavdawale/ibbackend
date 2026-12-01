# Frontend Sales Ledger Implementation Report

Date: 2026-12-01

## 1. Purpose and scope

This report hands off the backend sales-ledger contract for frontend implementation. The current workspace contains the backend API, not the retailer frontend; no UI code has been changed here.

The feature provides a read-only, tenant-scoped view of GST and non-GST invoices. It does not create or modify sales, payments, or invoice records.

## 2. Backend endpoint

`GET /api/sales/ledger`

The endpoint requires the user's existing authenticated session/token. Tenant scope is resolved by the backend from that authenticated request. Do not send a tenant ID, organization ID, or store ID to select ledger data.

### Query parameters

| Parameter | Type | Default | Behavior |
|---|---|---:|---|
| `page` | integer | `0` | Zero-based page number. Negative values return `400`. |
| `size` | integer | `25` | Requested page size; values above `100` are capped at `100`. |
| `search` | string | omitted | Partial match on invoice number, customer name, or customer phone. Maximum length is 200 characters. |
| `billType` | string | omitted | `GST` or `NON_GST` (case-insensitive). |
| `paymentStatus` | string | omitted | `PENDING`, `PARTIAL`, `PAID`, or `CANCELLED` (case-insensitive). |
| `from` | date | omitted | Inclusive lower bound on invoice date, `YYYY-MM-DD`. |
| `to` | date | omitted | Inclusive upper bound on invoice date, `YYYY-MM-DD`. |

If both dates are supplied, `from` must not be after `to`; otherwise the server returns `400`. Omit empty optional parameters rather than sending placeholder strings.

Example:

```text
GET /api/sales/ledger?page=0&size=25&search=Anita&billType=GST&from=2026-01-01&to=2026-01-31
```

Construct query strings using the frontend's URL/query-parameter utility so search text and dates are encoded safely.

## 3. Response contract

```json
{
  "content": [
    {
      "id": 812,
      "billType": "GST",
      "invoiceNo": "INV-2026-00812",
      "customerName": "Anita Traders",
      "customerPhone": "9876543210",
      "date": "2026-01-15",
      "total": 1250.00,
      "paid": 500.00,
      "due": 750.00,
      "paymentMethod": "UPI",
      "paymentStatus": "PARTIAL",
      "invoiceStatus": "PENDING"
    }
  ],
  "page": {
    "number": 0,
    "size": 25,
    "totalElements": 1,
    "totalPages": 1
  },
  "summary": {
    "salesTotal": 1250.00,
    "paidTotal": 500.00,
    "dueTotal": 750.00,
    "invoiceCount": 1,
    "cancelledCount": 0
  }
}
```

Money fields are JSON numbers backed by decimal database values. Use the existing application currency/number formatter; avoid converting amounts to floating-point for calculations.

### Row fields

- `id` and `billType` identify the source invoice. Keep both when constructing row keys because database IDs can overlap between GST and non-GST invoices.
- `date` is an ISO local date (`YYYY-MM-DD`).
- `total`, `paid`, and `due` are invoice amounts.
- `paymentStatus` is computed by the backend and is one of `PENDING`, `PARTIAL`, `PAID`, or `CANCELLED`.
- `invoiceStatus` is the stored invoice status. Display the received status rather than inferring it from payment amounts.

### Summary and pagination

- Summary values reflect the active search, type, status, and date filters, not only the current page.
- `salesTotal`, `paidTotal`, and `dueTotal` exclude cancelled invoices. `cancelledCount` reports cancelled invoices in the filtered result.
- `page.totalElements` is the filtered invoice count and matches `summary.invoiceCount`.
- Results are already sorted newest invoice date first. Use `page.number`, `page.size`, and `page.totalPages` for navigation; do not fetch all records to paginate in the browser.
- An empty result has an empty `content` array and `totalPages: 0`.

## 4. Recommended frontend behavior

1. Reuse the application's existing authenticated API client and session renewal behavior.
2. Provide search, GST/non-GST type, payment-status, and inclusive date-range filters.
3. Reset to page `0` whenever a filter changes. Debounce free-text search (approximately 300 ms) and ignore/cancel superseded requests to prevent stale results replacing newer ones.
4. Show summary totals and invoice count for the current filters. Keep loading, error, and empty states distinct.
5. On desktop and laptop, use a readable table with aligned amount columns and visible filter controls.
6. On tablets, allow filters to wrap and keep the most useful columns visible.
7. On mobile, use stacked invoice cards or a deliberately compact responsive layout; avoid forcing page-wide horizontal scrolling. Keep invoice number, customer, date, total, payment status, and due easy to scan.
8. Keep controls keyboard-operable, label inputs, announce result/loading changes accessibly, and do not rely on color alone for payment status.

## 5. Security and operational guidance

- Never add a tenant selector to this retailer-facing screen or trust a tenant identifier supplied by the browser.
- Do not log search text, customer phone numbers, or full invoice rows in client telemetry.
- Avoid persistent browser storage for ledger/customer data. Clear in-memory query data on logout or account/store switch.
- On `400`, show a field-level or filter-level validation message and preserve the user's inputs. On `401`, use the existing authentication flow; on `403`, show the existing access-denied state.
- The endpoint has no dedicated CSV/export route. Do not implement export by requesting all pages or downloading the current page as though it were a complete ledger.

## 6. Backend references

- API details: [SALES_LEDGER_API.md](./SALES_LEDGER_API.md)
- Controller: [SalesLedgerController.java](../src/main/java/org/ib/ibbackend/controller/SalesLedgerController.java)
- Response DTO: [SalesLedgerResponse.java](../src/main/java/org/ib/ibbackend/dto/SalesLedgerResponse.java)
- Row DTO: [SalesLedgerRow.java](../src/main/java/org/ib/ibbackend/dto/SalesLedgerRow.java)

## 7. Frontend verification checklist

- Requests use the existing authenticated API client and do not include tenant IDs.
- Filters serialize correctly; changing a filter resets pagination and refreshes the summary.
- Page changes use the server-provided page metadata and retain active filters.
- GST and non-GST rows with the same numeric ID remain distinct.
- Empty results, slow requests, `400`, `401`, and `403` responses have clear UI states.
- Layout remains usable on desktop, laptop, tablet, and narrow mobile widths, including keyboard and screen-reader navigation.
