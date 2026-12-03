# Frontend Handoff: Pharmacy Inventory and Procurement

**Date:** 2026-12-03
**Backend scope:** MEDICAL and PHARMACY tenants
**Frontend status:** This repository contains the backend/API implementation. Supplier procurement, stocktake, customer-return inspection, expired-stock disposal, replenishment, and expiry-action UI screens are not in this repository.

## 1. Purpose

This report gives the frontend team the API contracts, expected user flows, permissions, validations, response fields, and integration boundaries for supplier procurement and pharmacy stock-control screens in Retail 365.

The supported business path is:

**Supplier → purchase order → delivery/GRN → batch stock → supplier invoice → supplier payment/credit → customer sale**

Existing direct pharmacy stock receipts, pharmacy FEFO checkout, invoice cancellation, and RETAIL workflows remain separate and keep their current contracts.

## 2. Store gating and user access

- Read `GET /api/tenant/store-profile` and show pharmacy features only when `pharmacyInventoryEnabled` is `true` (`storeType` is `MEDICAL` or `PHARMACY`).
- Resolve tenant from the authenticated session. Do not send tenant IDs or let the user select another tenant.
- All procurement reads require a valid authenticated user belonging to the current tenant.
- Supplier/order/receipt/invoice/payment/return/cancel writes, inventory mutations (stocktake, return release, and expired disposal), and all expiry-action endpoints require one of the existing pharmacy inventory roles: `store_admin`, `store_manager`, or `inventory_manager`. Tenant-scoped inventory and replenishment reads require an authenticated active user belonging to the current tenant.
- Apply existing product catalog and billing permissions for product selection and customer checkout.
- Handle `401` with the existing sign-in flow, `403` as an access/role denial, `404` as a missing or disabled resource, `400` as input or business validation, and `409` as a conflict that needs review.
- Do not put patient names, prescriptions, or clinical information into supplier, batch, note, or reference fields.

## 3. Endpoint catalogue

Base path: `/api/pharmacy/procurement`

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/suppliers` | Create a supplier |
| `GET` | `/suppliers?page=0&size=50` | List suppliers |
| `PUT` | `/suppliers/{supplierId}` | Replace supplier details / set active state |
| `GET` | `/suppliers/{supplierId}/payables` | Supplier-wide bill/payment/credit summary |
| `POST` | `/purchase-orders` | Create a purchase order |
| `GET` | `/purchase-orders?page=0&size=50&supplierId={id}` | List orders, optionally for one supplier |
| `GET` | `/purchase-orders/{orderId}` | Read order and its receipt/payment/return history |
| `POST` | `/purchase-orders/{orderId}/receipts` | Receive one delivery and create a GRN |
| `PUT` | `/purchase-orders/{orderId}/invoice` | Record the supplier invoice |
| `POST` | `/purchase-orders/{orderId}/payments` | Record a supplier payment |
| `POST` | `/purchase-orders/{orderId}/returns` | Return received stock to the supplier |
| `POST` | `/purchase-orders/{orderId}/cancel` | Cancel an eligible unreceived order |

Inventory/support endpoints used by connected screens:

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/pharmacy/inventory/batches` | Show current batch balances and expiry |
| `GET` | `/api/pharmacy/inventory/alerts` | Low-stock and expiry counts |
| `GET` | `/api/pharmacy/inventory/movements` | Batch movement history |
| `GET` | `/api/pharmacy/inventory/write-offs` | Write-off history |
| `GET` | `/api/pharmacy/inventory/stocktakes` | Paged physical stocktake history |
| `GET` | `/api/pharmacy/inventory/stocktakes/{id}` | Stocktake detail with batch counts and differences |
| `POST` | `/api/pharmacy/inventory/stocktakes` | Reconcile existing batches using expected and counted quantities |
| `GET` | `/api/pharmacy/inventory/held-customer-returns` | List positive-quantity returned stock awaiting inspection |
| `POST` | `/api/pharmacy/inventory/batches/{id}/release-customer-return` | Record inspection and release accepted quantity into a verified batch |
| `GET` | `/api/pharmacy/inventory/expired-disposals` | Paged history of expired-batch disposals |
| `POST` | `/api/pharmacy/inventory/batches/{id}/dispose-expired` | Record controlled disposal of an expired batch |
| `GET` | `/api/pharmacy/inventory/replenishment-recommendations` | Paged, read-only minimum-stock replenishment advice |
| `GET` | `/api/pharmacy/inventory/expiry-actions/candidates` | Paged in-date batches approaching expiry |
| `GET` | `/api/pharmacy/inventory/expiry-actions` | Paged expiry action queue with optional filters |
| `GET` | `/api/pharmacy/inventory/expiry-actions/{id}` | Read one expiry action |
| `POST` | `/api/pharmacy/inventory/expiry-actions` | Assign an expiry follow-up action to a batch |
| `PUT` | `/api/pharmacy/inventory/expiry-actions/{id}` | Update an action using its expected version |
| `POST` | `/api/invoices` or `/api/non-gst-invoices` | Existing GST / non-GST checkout |
| `POST` | `/api/returns` | Existing customer return workflow |

## 4. Request contracts and UI validation

The server remains authoritative; mirror these checks in the UI for quicker feedback.

### 4.1 Supplier

`POST /api/pharmacy/procurement/suppliers`

```json
{
  "name": "Example Medical Distributors",
  "contactName": "Accounts Desk",
  "phone": "+91-0000000000",
  "email": "accounts@example.invalid",
  "gstin": "27ABCDE1234F1Z5",
  "address": "Pune"
}
```

| Field | Validation / behavior |
|---|---|
| `name` | Required; 1–160 characters |
| `contactName` | Optional; up to 120 characters |
| `phone` | Optional; up to 32 characters |
| `email` | Optional; valid email, up to 255 characters |
| `gstin` | Optional; up to 15 characters; unique per tenant when supplied |
| `address` | Optional; up to 500 characters |
| `active` | Optional boolean; new supplier defaults to `true` |

Supplier response fields: `id`, `name`, `contactName`, `phone`, `email`, `gstin`, `address`, `active`, `createdAt`.

The list includes active and inactive suppliers. Display inactive suppliers as unavailable for new purchase orders; the backend rejects using an inactive supplier for a new order. `PUT` is an update request, not a partial patch. Send the full desired supplier values; include `active` when its state should change. Supplier name is required on update as well.

### 4.2 Create a purchase order

`POST /api/pharmacy/procurement/purchase-orders`

```json
{
  "supplierId": 18,
  "purchaseOrderNumber": "PO-2026-0042",
  "notes": "Weekly replenishment",
  "items": [
    { "productId": 842, "quantity": 120, "unitCost": 15.75, "taxRate": 5.00 }
  ]
}
```

- Supplier must be active and belong to this tenant.
- Purchase-order number is required (max 80 characters) and unique within the tenant.
- At least one line is required.
- Each `productId` must belong to this tenant; a product may appear only once on an order.
- `quantity` must be a positive integer.
- `unitCost` is required and non-negative, up to 10 integer and 2 fractional digits.
- `taxRate` is optional, defaults to zero when omitted/null, and if supplied must be 0–100 with up to 2 fractional digits.
- `notes` is optional, up to 500 characters.
- Creating an order does **not** add stock.

Order response includes:

```json
{
  "id": 72,
  "supplierId": 18,
  "supplierName": "Example Medical Distributors",
  "purchaseOrderNumber": "PO-2026-0042",
  "status": "ORDERED",
  "supplierInvoiceNumber": null,
  "invoiceDate": null,
  "dueDate": null,
  "invoiceAmount": null,
  "notes": "Weekly replenishment",
  "createdAt": "...",
  "items": [
    {
      "id": 91,
      "productId": 842,
      "productName": "Example Medicine",
      "sku": "MED-842",
      "orderedQuantity": 120,
      "receivedQuantity": 0,
      "returnedQuantity": 0,
      "unitCost": 15.75,
      "taxRate": 5.00
    }
  ],
  "payable": {
    "status": "UNBILLED",
    "invoiceAmount": null,
    "paidAmount": 0.00,
    "creditAmount": 0.00,
    "outstandingAmount": 0.00,
    "supplierCredit": 0.00
  }
}
```

The `items[].id` is the purchase-order item ID needed when receiving stock and creating a supplier return. Keep product `id` and order-item `id` distinct in frontend state.

### 4.3 Receive a delivery / create GRN

`POST /api/pharmacy/procurement/purchase-orders/{orderId}/receipts`
Required header: `Idempotency-Key: <unique key for this intentional receipt>`

```json
{
  "supplierDeliveryReference": "DEL-9918",
  "items": [
    {
      "purchaseOrderItemId": 91,
      "batchNumber": "ABC2401",
      "expiryDate": "2027-08-31",
      "quantity": 60
    }
  ]
}
```

- `items` must not be empty.
- Every line needs a valid order-item ID, batch number (max 100 characters), expiry date, and positive integer quantity.
- The expiry date may be today or later; a past date is rejected.
- A line may not exceed its remaining ordered quantity. Several lines for the same order item can be used to receive multiple lots, but the combined receipt quantity is checked.
- The order must be `ORDERED` or `PARTIALLY_RECEIVED`.
- The existing batch number can be reused only when it is saleable and not a held legacy batch, and its expiry matches.
- Batch quantity, aggregate product quantity, receipt history, and both stock movement ledgers update in one backend transaction.
- Partial deliveries are supported. The status remains `PARTIALLY_RECEIVED` until every ordered unit has been received; then it is `RECEIVED`.
- The server generates `grnNumber`. Do not ask the user to create one.
- On the first successful request the status is `201`; a matching idempotent replay returns `200`. The response also includes `Idempotency-Replayed` and `idempotentReplay`.
- Reusing a key with a different payload returns `409`.

Receipt response fields: `id`, `grnNumber`, `purchaseOrderId`, `purchaseOrderNumber`, `supplierDeliveryReference`, `receivedAt`, `idempotentReplay`, and `items[]` with `productId`, `productName`, `batchId`, `batchNumber`, `expiryDate`, `quantity`.

**Retry UX:** Generate a new unique key for each intentional delivery submission. Keep the key and exact request together while submitting. For a network timeout, retry only the same request with the same key. If the page reloads and the outcome is uncertain, refresh the order and inspect receipt history/received quantities before creating a new receipt. Do not save medical/batch request data in localStorage. On success, clear the in-progress submission and refresh the order and batch list.

### 4.4 Record the supplier invoice

`PUT /api/pharmacy/procurement/purchase-orders/{orderId}/invoice`

```json
{
  "invoiceNumber": "SUP-INV-4882",
  "invoiceDate": "2026-12-03",
  "dueDate": "2026-12-17",
  "invoiceAmount": 1984.50
}
```

- Requires at least one received unit.
- `invoiceNumber` is required, max 120 characters, unique for that supplier within the tenant.
- `invoiceDate` and positive `invoiceAmount` are required.
- `dueDate` is optional and cannot be before `invoiceDate`.
- One supplier invoice can be attached to a purchase order. Re-submitting the same values is accepted; a different second invoice returns `409`.
- The endpoint returns the full purchase order with receipt/payment/return history and payable summary.

### 4.5 Record supplier payment

`POST /api/pharmacy/procurement/purchase-orders/{orderId}/payments`
Required header: `Idempotency-Key: <unique key for this intentional payment>`

```json
{
  "amount": 1000.00,
  "method": "BANK_TRANSFER",
  "referenceNumber": "UTR-EXAMPLE"
}
```

- Requires a supplier invoice on the order.
- Amount must be positive, max 10 integer and 2 fractional digits.
- Supported method values: `CASH`, `BANK_TRANSFER`, `UPI`, `CARD`, `CHEQUE`, `OTHER`. Send the canonical uppercase value.
- Reference is optional, max 255 characters.
- Payment may not exceed invoice amount minus earlier payments and supplier credits.
- Same key + same request replays with `200`; new payment returns `201`. Response has `idempotentReplay` and `Idempotency-Replayed`.
- Reusing a key for another order, amount, method, or reference returns `409`.

Response fields: `id`, `purchaseOrderId`, `amount`, `method`, `referenceNumber`, `paidAt`, `idempotentReplay`.

Do not treat an unsaved payment form as a completed payment. On success refresh order detail and payable summary. Payments here are not the customer collection/cash-handover workflow.

### 4.6 Return stock to supplier

`POST /api/pharmacy/procurement/purchase-orders/{orderId}/returns`
Required header: `Idempotency-Key: <unique key for this intentional return>`

```json
{
  "creditNoteNumber": "CN-771",
  "reason": "Damaged packs accepted by supplier",
  "items": [
    { "purchaseOrderItemId": 91, "batchId": 133, "quantity": 2 }
  ]
}
```

- Requires the supplier invoice to have been recorded.
- Credit-note number is required, max 120 characters, unique per tenant.
- Reason is required, max 500 characters.
- At least one line is required; order item, batch, and positive quantity are required.
- Each order-item/batch pair may appear once in the request.
- The return quantity cannot exceed the remaining quantity received from that exact batch or current on-hand batch quantity.
- Batch and aggregate product quantities decrease atomically; the supplier credit reduces the order payable.
- The credit is computed from original order unit cost plus recorded tax rate; freight, discounts, or external credit amounts are not editable in this workflow.
- Same key + same payload replays with `200`; a new return returns `201`. `idempotentReplay` and `Idempotency-Replayed` are available.

Response includes `id`, `purchaseOrderId`, `creditNoteNumber`, `reason`, `idempotentReplay`, `createdAt`, `items[]` with product/batch/quantity/credit fields, total `creditAmount`, and updated `payable`.

On success refresh order detail and batches. If the user reports returned goods to the supplier but does not yet have a credit note, the current API requires that note before this return can be recorded; do not fabricate one.

### 4.7 Cancel a purchase order

`POST /api/pharmacy/procurement/purchase-orders/{orderId}/cancel`

Only an `ORDERED` order with no received goods, supplier invoice, or payment can be cancelled. There is no edit/delete endpoint for order lines. Ask for explicit confirmation before cancellation, and refresh order detail on success. A rejected cancellation returns `409`.

### 4.8 Batch stocktake and reconciliation

`POST /api/pharmacy/inventory/stocktakes`

Required header: `Idempotency-Key: <unique key for this count submission>`

```json
{
  "reason": "Month-end physical count",
  "items": [
    { "batchId": 133, "expectedQuantity": 24, "countedQuantity": 22 }
  ]
}
```

- Start from the current batch list and show its system quantity. Submit only batches the staff physically counted; a batch ID may appear only once.
- `expectedQuantity` is the current system quantity the counter saw before counting. If stock changed meanwhile, the API returns `409`; refresh and recount instead of silently resubmitting a stale count.
- Quantities must be zero or greater. A stocktake can only reconcile existing batches; unknown stock must go through the proper receipt/opening-stock process.
- The response contains the stocktake ID, reason, timestamp, and each batch's before, counted, and difference quantities. History is available from `GET /api/pharmacy/inventory/stocktakes` and detail from `GET /api/pharmacy/inventory/stocktakes/{id}`.
- Reuse the same key and identical payload for an uncertain retry. A changed payload with that key is a conflict.

### 4.9 Inspect and release customer-return stock

First load `GET /api/pharmacy/inventory/held-customer-returns`. This list contains returned batches still held from sale, with the current remaining quantity and original return movement reference.

`POST /api/pharmacy/inventory/batches/{batchId}/release-customer-return`

Required header: `Idempotency-Key: <unique key for this inspection>`

```json
{
  "batchNumber": "ABC2401",
  "expiryDate": "2027-08-31",
  "quantity": 2,
  "inspectionNote": "Seal intact; checked by pharmacist"
}
```

- Require the actual manufacturer batch number, non-expired expiry date, inspected quantity, and a short note. Do not copy identity from customer-provided information without checking the pack.
- Only an existing held customer-return batch can be released. The inspected quantity must not exceed the held quantity.
- The response identifies the new or matched verified batch and remaining held quantity. Product total does not change; the stock moves from held to saleable. The customer return/refund record is separate.
- Refresh the held-return list, batch balances, and movement history after success. Keep the same idempotency key and payload for an uncertain retry.

### 4.10 Dispose of expired stock

Use `GET /api/pharmacy/inventory/batches?expiryBefore=<yesterday>&includeEmpty=false` to find batches with positive stock that expired before today. The server independently checks the batch expiry during disposal.

`POST /api/pharmacy/inventory/batches/{batchId}/dispose-expired`

Required header: `Idempotency-Key: <unique key for this disposal>`

```json
{
  "quantity": 4,
  "disposalMethod": "APPROVED_DISPOSAL_PROVIDER",
  "reason": "Expired stock removed from shelf",
  "disposalReference": "WASTE-REF-9"
}
```

- Only `APPROVED_DISPOSAL_PROVIDER`, `INTERNAL_DESTRUCTION`, or `OTHER` are accepted. `disposalReference` is optional; the reason is required and limited to 350 characters.
- Only an inventory writer can record a disposal. The batch must have an expiry date earlier than today; an in-date, undated, or empty batch is rejected.
- Use the supplier-return endpoint for goods returned to a supplier; this disposal API does not create supplier credits or claim compliance with local waste rules.
- The response includes batch/product IDs, expiry date, disposed quantity, remaining quantities, method, reference, and `idempotentReplay`. History is available from `GET /api/pharmacy/inventory/expired-disposals`.
- Keep the same key and payload for an uncertain retry. A changed payload with that key is a conflict.

### 4.11 Replenishment recommendations

`GET /api/pharmacy/inventory/replenishment-recommendations?page=0&size=50`

The endpoint returns only products with configured `minimumStock > 0` whose positive, saleable, unexpired (or undated) batch quantity is below that minimum. Each row includes:

```json
{
  "productId": 18,
  "productName": "Example tablets",
  "sku": "MED-018",
  "minimumStock": 20,
  "productQuantity": 7,
  "batchQuantity": 7,
  "saleableQuantity": 5,
  "inventoryConsistent": true,
  "reviewRequired": false,
  "suggestedOrderQuantity": 15,
  "basis": "MINIMUM_STOCK_GAP"
}
```

- Treat `suggestedOrderQuantity` as a starting point for staff review, not a generated purchase order. This calculation does not use sales velocity, supplier lead time, pack size, open purchase orders, or forecast demand.
- `productQuantity` and `batchQuantity` include the current stored totals. When these differ, `inventoryConsistent` is false, `reviewRequired` is true, and the suggestion is zero; reconcile stock before ordering.
- The list is paginated, tenant-scoped, and read-only. Creating or approving a purchase order remains a separate explicit user action.

### 4.12 Expiry follow-up action queue

**Find candidates:** `GET /api/pharmacy/inventory/expiry-actions/candidates?withinDays=90&page=0&size=50`

`withinDays` must be between 1 and 365. Candidates have positive, saleable stock and an expiry date from today through the requested window. They include batch/product IDs, batch number, expiry date, days until expiry, and current available quantity.

**Create an action:** `POST /api/pharmacy/inventory/expiry-actions`

```json
{
  "batchId": 72,
  "assignedUserId": 9,
  "dueDate": "2027-01-15",
  "note": "Check return eligibility and separate from shelf stock"
}
```

- Assignee is optional. When supplied, it must be an active same-tenant inventory manager, store manager, or store admin. Never send a tenant ID.
- Due date must be today or later and no later than the batch expiry. The batch must still have positive saleable stock and not be expired.
- A batch can have only one `OPEN` or `IN_PROGRESS` action. A duplicate active action returns `409`; refresh the queue before retrying.
- Actions use `OPEN`, `IN_PROGRESS`, `REVIEWED`, and `CANCELLED`. Updates include the current `version` as `expectedVersion`; on `409`, reload the item and resolve the conflict rather than overwriting.
- `REVIEWED` and `CANCELLED` are terminal. Updates return the batch, assignment, note, due date, status, audit user IDs/timestamps, and new version.
- List filters are `status`, `assignedUserId`, `dueFrom`, and `dueTo`; page size is capped at 100. Show overdue state from `dueDate` in the UI.
- Keep notes operational and non-clinical. Do not put patient names, prescriptions, or other sensitive health information in notes.
- This is an on-demand task queue. The backend does not send push/email reminders or run scheduled expiry polling; the UI should load candidates and actions when the user opens or refreshes the screen.

## 5. Response models and UI state

### 5.1 Order statuses

| Status | UI meaning |
|---|---|
| `ORDERED` | Created; no completed receipt yet |
| `PARTIALLY_RECEIVED` | Some quantity received; more may be received |
| `RECEIVED` | All ordered quantities received |
| `CANCELLED` | Cancelled before receipt/invoice/payment |

The supplier invoice may be recorded after a partial receipt; invoice capture only requires at least one received unit. Avoid assuming that `RECEIVED` is required before invoicing.

### 5.2 Payable statuses

| Status | UI meaning |
|---|---|
| `UNBILLED` | No supplier invoice recorded |
| `UNPAID` | Invoice recorded, no payment or credit |
| `PARTIALLY_SETTLED` | Payment or supplier credit exists and positive amount is still owed |
| `SETTLED` | Invoice is exactly covered by payments and credits |
| `CREDIT_BALANCE` | Payments and credits exceed the invoice amount |

`outstandingAmount` is never negative; show excess separately as `supplierCredit`. For a supplier-wide summary, the response fields are `supplierId`, `supplierName`, `invoiceAmount`, `paidAmount`, `creditAmount`, `outstandingAmount`, `supplierCredit`.

### 5.3 Paging

Supplier and purchase-order lists are Spring Data `Page` responses, with content and paging metadata. Requests default to page `0`, size `50`; backend treats negative page as `0`, non-positive size as `50`, and caps size at `100`. Preserve the returned page/size/total metadata in list UI. Supplier list sorts by name then ID; order list sorts newest first.

`GET /purchase-orders/{orderId}` includes complete receipt, payment, and return arrays. List orders do not include those history arrays. Use detail-on-demand instead of fetching every order detail for a list. Per-order histories are not paginated by this API.

## 6. Suggested screen and interaction flow

1. **Procurement landing page:** supplier selector/search, supplier payable totals, paged order list, status filters in the UI, and “New supplier” / “New purchase order” actions.
2. **Supplier form:** required name, optional contact/GSTIN, active indicator. Prevent selecting an inactive supplier on a new order.
3. **Order form:** supplier, unique PO number, notes, product picker from the existing product catalog, quantity, unit cost, tax rate. Show estimated line values as a convenience, but label them estimates—the submitted supplier invoice is the payable source.
4. **Order detail:** status, item ordered/received/returned quantities, unit cost/tax, payable summary, then history sections for GRNs, payments, and supplier returns.
5. **Receive delivery:** select remaining order lines; add one entry per physical lot; capture batch, expiry, quantity, and delivery reference. Make physical checks explicit and allow multiple batches/partial quantities. Confirm before saving and display the generated GRN.
6. **Supplier invoice:** allow after at least one receipt. Capture invoice number, invoice date, optional due date, and actual invoice amount. Avoid silently calculating or replacing the supplier's total.
7. **Payment:** show current outstanding and supplier credit before entering amount/method/reference. Require user confirmation and an idempotency key per intentional submission.
8. **Supplier return:** select an order item and its batches from the order’s receipt history/current batch data. Show remaining received and current stock; require supplier credit-note number and reason; confirm the amount shown by the backend.
9. **Stocktake:** let an authorized manager start from a current batch list, capture physical quantity per batch, and submit the batch ID, expected system quantity, counted quantity, and reason. If the server reports a stale count (`409`), refresh and recount rather than overwriting.
10. **Customer-return inspection:** show only batches from the held-return endpoint. Require the actual manufacturer batch, expiry, inspected quantity, and inspection note. Explain that only inspected units become saleable and the refund is a separate workflow.
11. **Expired stock disposal:** show expired positive-quantity batches, require the disposal method and reason, confirm the quantity being removed, and refresh the batch, expiry alerts, and disposal history on success.
12. **Replenishment:** show the read-only suggestions with minimum, saleable, and total quantities. Flag inconsistent totals for stock review; let staff open the separate purchase-order form to proceed.
13. **Expiry follow-up:** show candidates with soonest expiry first; allow an authorized manager to assign a due date and staff member; provide status, assignee, and due-date filters; refresh after create/update and handle version conflicts.
14. **After mutations:** refresh the affected order, supplier payable summary, batch balances, alerts, and any relevant movement history. Keep status, success, and error state explicit.

Use the existing design system and authenticated HTTP client. Keep filters and forms keyboard accessible; label units and dates; use text/icon indicators alongside colors for expiry and status; support loading, empty, retry, and permission-denied states.

## 7. Error and retry behavior

| Status | Frontend behavior |
|---|---|
| `400 Bad Request` | Show field or business validation; preserve user input; explain quantity, expiry, date, method, or payable limit. |
| `401 Unauthorized` | Run existing authentication flow. |
| `403 Forbidden` | Explain that the user lacks permission; do not offer repeated submission. |
| `404 Not Found` | Refresh data and explain that supplier, order, product, or batch is missing or not available to this store. |
| `409 Conflict` | Refresh order/batch/payable data; explain duplicate number, changed state, reused idempotency key, or stock inconsistency. Do not silently retry with a new key. |
| Network error / timeout | Do not assume failure. Check the relevant order history and balances; retry only with the same key and identical payload if that exact request is still available. |

Never report success before the API confirms it. Never silently create a replacement supplier, PO, receipt, payment, or return when an existing request has an uncertain outcome.

## 8. Backend boundaries and frontend decisions

The current backend does not provide:

- Supplier search/filter beyond paged listing; supplier list includes inactive suppliers.
- Purchase-order line editing, deletion, or supplier transmission.
- Multiple supplier invoices per order, invoice-line matching, OCR, automatic tax/freight/discount reconciliation, or accounting integration.
- Supplier payment update, void, refund, or payment-list endpoint outside order detail.
- Paginated receipt/payment/return histories within order detail.
- Frontend screens; API availability does not mean the user's deployed app already exposes these actions.
- Bank-statement/accounting reconciliation, sales-velocity or lead-time replenishment forecasts, purchase-order auto-creation, and scheduled/push expiry reminders.
- Pharmacy prescription validation, controlled-drug register, recall workflows, or regulatory reporting.

Do not imply these features in labels, totals, or completion messaging. If the product requires editable orders, multiple supplier bills, payment reversals, or large-scale paginated order histories, request an API extension before implementing an unsafe client-side workaround.

Supplier payments and credits are procurement records. They do not update customer receivables, cashier collections, or cash handover. Customer returns are handled through the separate `/api/returns` flow; pharmacy-returned stock is held from sale. Invoice cancellation is a separate billing correction and restores original allocations where possible.

## 9. Deployment and verification

- Apply Flyway migrations `V46__add_pharmacy_supplier_procurement.sql`, `V47__add_pharmacy_stocktake_and_return_release.sql`, and `V48__add_pharmacy_expiry_actions.sql` before the frontend calls the corresponding routes.
- Replenishment recommendations do not require a schema migration; the API is advisory and does not create purchase orders.
- The expired-disposal workflow uses the existing batch and movement tables; it does not require another schema migration.
- Ensure the frontend uses its existing authenticated client and tenant context; no tenant ID should be sent.
- Run the current backend test suite before release; targeted tests cover replenishment mapping and expiry-action assignment, tenant isolation, stale-version conflicts, and role denial.
- Suggested frontend acceptance checks:
  - Retail tenant does not see procurement controls and existing retail screens behave as before.
  - Medical/pharmacy tenant can create a supplier and order with existing tenant products.
  - A partial delivery updates GRN, batch/product quantities, order received amount, and order status once.
  - Invalid/expired batches, over-receipts, duplicate identifiers, and cross-tenant IDs show errors without false success.
  - Matching retry does not duplicate receipt/payment/return; changed payload with reused key shows conflict.
  - Invoice, payment, supplier credit, and outstanding amount refresh consistently.
  - Supplier return reduces the selected batch and product quantity and increases supplier credit.
  - Replenishment excludes non-saleable/expired stock, flags mismatched stock totals, and never creates an order.
  - Expiry actions cannot be assigned across tenants, cannot duplicate an active action for a batch, and reject stale versions.
  - Checkout continues to use existing invoice APIs and displays batch allocation information when returned.

## 10. Relevant backend references

- Controller: `src/main/java/org/ib/ibbackend/pharmacy/controller/PharmacyProcurementController.java`
- Service and response mapping: `src/main/java/org/ib/ibbackend/pharmacy/service/PharmacyProcurementService.java`
- Request DTOs: `src/main/java/org/ib/ibbackend/pharmacy/dto/`
- Database migration: `src/main/resources/db/migration/V46__add_pharmacy_supplier_procurement.sql`
- Stocktake and held-return API: `src/main/java/org/ib/ibbackend/pharmacy/controller/PharmacyInventoryController.java`
- Stocktake and held-return migration: `src/main/resources/db/migration/V47__add_pharmacy_stocktake_and_return_release.sql`
- Replenishment endpoint: `src/main/java/org/ib/ibbackend/pharmacy/service/PharmacyInventoryService.java`
- Expiry action API/service: `src/main/java/org/ib/ibbackend/pharmacy/controller/PharmacyExpiryActionController.java`, `src/main/java/org/ib/ibbackend/pharmacy/service/PharmacyExpiryActionService.java`
- Expiry action migration: `src/main/resources/db/migration/V48__add_pharmacy_expiry_actions.sql`
- User workflow guide: `docs/RETAIL_365_MEDICAL_PHARMACY_SUPPLIER_USER_GUIDE_v2.docx`
- Existing batch/expiry integration notes: `docs/FRONTEND_PHARMACY_INVENTORY_IMPLEMENTATION_REPORT.md`
