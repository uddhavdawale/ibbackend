# Pharmacy Inventory Backend and Frontend Integration Report

Date: 2026-12-02

## 1. Scope and implementation summary

This workspace contains the Retail 365 backend, not the retailer frontend. The backend now has an isolated, tenant-gated inventory path for `MEDICAL` and `PHARMACY` stores. `RETAIL` remains the default, and existing retail inventory, uploads, invoices, and response shapes remain on their previous paths.

The pharmacy stock model tracks product stock by batch and expiry. It supports stock receiving, FEFO sales, invoice cancellation restoration, batch write-off, alerts, and a paged batch movement history. Product quantity remains the existing aggregate on-hand value and is updated in the same transaction as the batch ledger and existing inventory movement ledger.

## 2. Store-type activation

Store types are `RETAIL`, `MEDICAL`, and `PHARMACY`. `MEDICAL` and `PHARMACY` use the same pharmacy inventory behavior.

New root-store signup may provide:

```json
{ "storeType": "PHARMACY" }
```

Omit it or use `RETAIL` for existing behavior. Child users inherit their existing tenant and cannot change its type through signup.

For an existing tenant, an authenticated `store_admin` can read:

```text
GET /api/tenant/store-profile
```

Example:

```json
{
  "storeType": "RETAIL",
  "pharmacyInventoryEnabled": false
}
```

Enable the pharmacy path with:

```text
PUT /api/tenant/store-profile/type
Content-Type: application/json

{ "storeType": "MEDICAL" }
```

The activation is tenant-scoped and transactional. Positive existing quantities are represented as `LEGACY-<productId>` batches. Existing product-level expiry is copied, but every opening batch is held from sale until staff verifies its actual batch number and expiry. Pharmacy mode cannot be switched back to `RETAIL`, avoiding silent loss of lot-ledger consistency.

## 3. Pharmacy inventory endpoints

All endpoints below require the existing authenticated session/token. Tenant scope comes from authentication and `TenantContext`; never send a tenant ID to select inventory.

### 3.1 Receive batch stock

```text
POST /api/pharmacy/inventory/receipts
Idempotency-Key: <unique request key>
```

```json
{
  "productId": 842,
  "batchNumber": "ABC2401",
  "expiryDate": "2027-08-31",
  "quantity": 120,
  "purchasePrice": 15.75,
  "supplierReference": "PUR-2026-0051"
}
```

`productId`, batch number, future/current expiry date, and positive quantity are required. Purchase price and supplier reference are optional. A replay with the same idempotency key and payload does not receive stock twice; reusing the key with a different payload returns `409`. Return requests with a key on every attempt, including retries.

Create a new product with zero quantity, then receive stock here. Increasing pharmacy stock through generic product edits or bulk upload is rejected because those flows do not include lot/expiry details. Bulk upload remains unchanged for `RETAIL`.

### 3.2 Verify migrated opening stock

Before selling an opening batch, verify its real lot identity and expiry:

```text
POST /api/pharmacy/inventory/batches/31/verify
Idempotency-Key: <unique verification key>
Content-Type: application/json

{ "batchNumber": "ABC2401", "expiryDate": "2027-08-31", "quantity": 12 }
```

Only migrated `LEGACY-*` opening batches can be verified. Set `quantity` to the physically counted amount for this actual lot; repeat with a new key for each lot until the held opening balance reaches zero. The operation transfers quantity from the held legacy balance into a saleable verified batch without changing aggregate product quantity. Expired batches and conflicting batch numbers/expiry are rejected. Reusing the same key and payload is safe.

### 3.3 List batches

```text
GET /api/pharmacy/inventory/batches?page=0&size=50&productId=842&expiryBefore=2027-09-01&includeEmpty=false
```

Optional filters:

| Parameter | Meaning |
|---|---|
| `productId` | Restrict to one product |
| `expiryBefore` | Include batches expiring on or before `YYYY-MM-DD` |
| `includeEmpty` | Include depleted batches; default `false` |
| `page` | Zero-based; negative values are treated as page zero |
| `size` | Defaults to `50`, capped at `100` |

Batch rows include `batchNumber`, `expiryDate`, `availableQuantity`, `saleable`, and `legacyBatch`. Highlight legacy rows so stores can verify imported lot information.

### 3.4 Alerts

```text
GET /api/pharmacy/inventory/alerts?expiryWindowDays=90
```

Returns `lowStockProductCount`, `expiredBatchCount`, `expiringBatchCount`, and the effective `expiryWindowDays`. The expiry window is clamped to 0–365 days. Low stock means product quantity is less than or equal to its configured minimum.

### 3.5 Batch movement history

```text
GET /api/pharmacy/inventory/movements?productId=842&from=2026-12-01&to=2026-12-31&page=0&size=50
```

Date filters are inclusive ISO local dates. Rows expose batch, movement type, quantity delta, before/after balances, reference, note, and timestamp. Results are tenant-scoped and paged (size capped at `100`).

### 3.6 Batch write-off

```text
POST /api/pharmacy/inventory/batches/31/write-off
Content-Type: application/json

{ "quantity": 4, "reason": "Damaged packaging" }
```

This removes quantity from that batch and the aggregate product quantity atomically. Only store admins, store managers, and inventory managers can receive or write off stock. Products with batch history cannot be deleted; preserve the trace by keeping the product record.

After saving, review the write-off in the paginated write-off history endpoint below. If a save times out, check the batch and history before submitting another write-off.

### 3.7 Batch write-off history

```text
GET /api/pharmacy/inventory/write-offs?productId=842&from=2026-12-01&to=2026-12-31&page=0&size=50
```

Returns paginated `WRITE_OFF` movements only, scoped to the authenticated tenant. Rows include product, batch, negative quantity delta, before/after batch balance, write-off reason, reference, and timestamp. Use this view to review write-offs even after a batch is depleted; date filters are inclusive ISO local dates and page size is capped at `100`.

## 4. Billing and invoice behavior

- GST (`POST /api/invoices`) and non-GST (`POST /api/non-gst-invoices`) continue to use existing checkout APIs and the shared secured stock mutation service.
- For pharmacy tenants, sale quantities are allocated from saleable, unexpired batches in FEFO order (earliest expiry first; received time breaks ties).
- Expired, held, and unknown-expiry batches are not eligible for checkout. Insufficient eligible quantity returns a client error; do not infer availability from the product aggregate alone.
- The response for a pharmacy invoice includes `pharmacyBatchAllocations` entries with product, batch, expiry, and sold quantity. GST invoice detail (`GET /api/invoices/{id}`) and non-GST invoice detail (`GET /api/non-gst-invoices/{id}`) include the same field. Retail responses omit it.
- Existing invoice cancellation routes restore stock to the original batch allocations. For older invoices created before pharmacy activation, restored stock with no recoverable batch identity is held for review.
- Existing return-order stock is also held as non-saleable. This prevents returned medicines from silently re-entering sale stock.
- A stock shortage or expired-only balance must produce a visible checkout error and leave invoice and stock state unchanged.

The existing invoice number and invoice/payment behavior is otherwise unchanged. The frontend should continue using existing invoice idempotency support and authenticated API clients.

## 5. Frontend workflow and responsive UX

1. On login/account switch, fetch `/api/tenant/store-profile`. Show pharmacy-specific screens and checkout details only when `pharmacyInventoryEnabled` is true; do not infer store type from a user-controlled local preference.
2. Provide product selection, batch number, expiry, quantity, optional purchase cost, and supplier reference on stock receiving. Send a new `Idempotency-Key` for each intentional receipt and reuse it only for retries.
3. Show per-batch stock and expiry status alongside aggregate stock. Make unknown-expiry legacy stock and non-saleable returns visibly distinct.
4. On checkout, use backend invoice responses as the source of truth. Display batch/expiry allocations on invoice/receipt print views and refresh stock after sale or cancellation.
5. Show the alert summary and let users open the expiring/expired batch list. Require a confirmation and a reason before write-off, then provide a paginated write-off history view.
6. On desktop/laptop, use a compact batch table with fixed, aligned quantity/expiry columns. On tablets, allow filter wrapping and keep product/batch/expiry visible. On phones, use stacked batch cards; keep expiry and remaining quantity prominent and avoid page-wide horizontal scrolling.
7. Support keyboard navigation and screen readers; label search/date/quantity inputs, announce result counts, and use text/icons in addition to color for expired/expiring/held state. Keep loading, empty, validation, authorization, and server-error states separate.

## 6. Security, consistency, and cloud cost

- Tenant IDs are resolved on the server. Batch, product, alert, movement, invoice, and write-off queries are scoped to the current tenant.
- Product and tenant locks serialize conflicting stock operations. Pharmacy batch updates, aggregate product quantity, and both movement ledgers commit in the same database transaction.
- Database checks prevent negative batch balances and invalid movement snapshots. FEFO, tenant/product, history, and idempotency indexes support bounded/index-backed queries.
- Pharmacy endpoints return capped pages and do not load all tenant inventory. Movement history is read from the dedicated indexed batch ledger; no additional third-party service or recurring cloud job is required.
- Do not log full customer/invoice bodies or store batch/medical data in persistent browser storage. Clear pharmacy query data on logout/store switch.
- Handle `400` as input/stock/expiry validation, `401` with existing authentication flow, `403` as role/access denial, `404` as missing or disabled pharmacy resource, and `409` as idempotency or stock consistency conflict.

## 7. Database and rollout notes

Flyway `V44__add_pharmacy_batch_inventory.sql` adds the defaulted tenant store type, batch table, batch movement table, and supporting indexes. `V45__allow_receipt_inventory_movements.sql` updates the inventory movement type constraint to allow pharmacy receipts. Existing tenants remain `RETAIL`; existing product quantities are not rewritten during migration. Existing stock is mapped into opening batches only when a store admin enables pharmacy mode. No prior migration is modified.

Deploy the backend and allow Flyway to apply V44 before sending pharmacy requests. Validate an existing tenant’s product quantities and expiry data before enabling the pharmacy mode. Unknown-expiry stock is intentionally held and needs staff review/receipt correction.

## 8. Explicitly out of scope

This is the core inventory-and-checkout workflow, not a full pharmacy compliance suite. It does not currently implement supplier master records/purchase-order matching, prescription capture/validation, controlled-drug registers, batch recall workflows, or automated regulatory reporting. Do not represent the current APIs as providing those compliance controls; scope them separately against applicable business and regulatory requirements.
