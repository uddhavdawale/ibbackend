# Sales ledger API

`GET /api/sales/ledger` returns a tenant-scoped, newest-first ledger of GST and non-GST invoices. It is read-only and uses existing invoice and payment snapshots; it does not add a second ledger table or alter invoice/payment behavior.

All requests require authentication. The tenant comes from the authenticated request context; callers cannot select another tenant with a query parameter.

## Query parameters

- `page` (default `0`): zero-based page.
- `size` (default `25`, maximum `100`): page size. Larger sizes are capped.
- `search`: partial match on customer name, phone, or invoice number.
- `billType`: `GST` or `NON_GST`.
- `paymentStatus`: `PENDING`, `PARTIAL`, `PAID`, or `CANCELLED`.
- `from`, `to`: inclusive invoice-date bounds in `YYYY-MM-DD` format.

Example: `/api/sales/ledger?page=0&size=25&from=2026-01-01&to=2026-01-31&billType=GST`

The response contains `content`, `page` metadata, and a filtered `summary`. Rows include invoice type and ID, customer, date, total, paid, due, payment method, computed payment status, and invoice status. Summary totals exclude cancelled invoices; `cancelledCount` reports the number of cancelled invoices in the filtered result.

No schema migration is required. Existing tenant/date indexes support this paginated query, keeping database work limited to the requested page and its filtered aggregate.
