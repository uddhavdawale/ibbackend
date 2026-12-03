# Pharmacy Supplier Procurement Flow

This backend flow adds supplier purchasing alongside the existing pharmacy batch inventory APIs. It does not change the existing direct batch receipt route or the retail inventory path.

## End-to-end workflow

1. **Register a supplier** with `POST /api/pharmacy/procurement/suppliers`.
2. **Create a purchase order** with `POST /api/pharmacy/procurement/purchase-orders`. Select existing tenant products and capture ordered quantity, unit cost, and optional tax rate. Creating the order marks it `ORDERED`; it does not change stock.
3. **Receive delivered medicines** with `POST /api/pharmacy/procurement/purchase-orders/{id}/receipts`. Include each purchase-order item, the manufacturer's batch number, expiry date, and quantity received. A request can receive part of an order or multiple batches. The transaction creates a GRN, updates batch and product stock, and writes both existing inventory ledgers. Reusing the same `Idempotency-Key` and payload replays the GRN without receiving stock twice.
4. **Record the supplier bill** with `PUT /api/pharmacy/procurement/purchase-orders/{id}/invoice`. The order must have at least one receipt. One supplier invoice can be attached to a purchase order; invoice numbers are unique per supplier and tenant.
5. **Record outgoing payments** with `POST /api/pharmacy/procurement/purchase-orders/{id}/payments`. Payments require a supplier invoice, are idempotent, and cannot exceed the payable after supplier credits.
6. **Return goods to a supplier** with `POST /api/pharmacy/procurement/purchase-orders/{id}/returns`. Returns identify the originating order item and batch, require a supplier credit note and reason, and cannot exceed either the originally received quantity from that batch or current on-hand batch stock. Stock and the inventory ledger are reduced atomically; the credit lowers the order's payable.
7. **Sell the medicine** through the existing GST or non-GST invoice endpoint. Existing pharmacy logic allocates unexpired saleable batches in FEFO order. Invoice details retain the batch allocations.

## Example API requests

All endpoints require the existing authenticated tenant context. The backend derives the tenant from the authenticated user; do not send a tenant ID.

### Supplier

```http
POST /api/pharmacy/procurement/suppliers
Content-Type: application/json

{
  "name": "Example Medical Distributors",
  "contactName": "Accounts Desk",
  "phone": "+91-0000000000",
  "email": "accounts@example.invalid",
  "gstin": "27ABCDE1234F1Z5",
  "address": "Pune"
}
```

`GET /api/pharmacy/procurement/suppliers?page=0&size=50` lists tenant suppliers. `PUT /api/pharmacy/procurement/suppliers/{supplierId}` updates details or deactivates a supplier; inactive suppliers cannot be used for new orders. `GET /api/pharmacy/procurement/suppliers/{supplierId}/payables` summarizes all invoices, payments, credits, and remaining payable/credit for that supplier.

### Purchase order

```http
POST /api/pharmacy/procurement/purchase-orders
Content-Type: application/json

{
  "supplierId": 18,
  "purchaseOrderNumber": "PO-2026-0042",
  "notes": "Weekly replenishment",
  "items": [
    { "productId": 842, "quantity": 120, "unitCost": 15.75, "taxRate": 5.00 }
  ]
}
```

Each product may appear once per order. The response includes the generated purchase-order item ID needed for receiving. Orders are listed with `GET /api/pharmacy/procurement/purchase-orders?page=0&size=50&supplierId=18`; retrieve the full receipt, payment, and return history with `GET /api/pharmacy/procurement/purchase-orders/{id}`.

### Goods receipt / GRN

```http
POST /api/pharmacy/procurement/purchase-orders/72/receipts
Idempotency-Key: grn-2026-0042-1
Content-Type: application/json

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

Use the PO item ID returned when the order was created. A second receipt may receive the remainder or other batches. Expired stock and over-receipts are rejected. The generated `grnNumber` is available in the response and purchase-order detail.

### Supplier invoice and payment

```http
PUT /api/pharmacy/procurement/purchase-orders/72/invoice
Content-Type: application/json

{
  "invoiceNumber": "SUP-INV-4882",
  "invoiceDate": "2026-12-03",
  "dueDate": "2026-12-17",
  "invoiceAmount": 1984.50
}
```

```http
POST /api/pharmacy/procurement/purchase-orders/72/payments
Idempotency-Key: supplier-payment-72-1
Content-Type: application/json

{
  "amount": 1000.00,
  "method": "BANK_TRANSFER",
  "referenceNumber": "UTR-EXAMPLE"
}
```

Supported payment methods: `CASH`, `BANK_TRANSFER`, `UPI`, `CARD`, `CHEQUE`, and `OTHER`. Purchase-order detail includes `payable.status`, `invoiceAmount`, `paidAmount`, `creditAmount`, `outstandingAmount`, and any `supplierCredit`.

### Supplier return

```http
POST /api/pharmacy/procurement/purchase-orders/72/returns
Idempotency-Key: supplier-return-72-1
Content-Type: application/json

{
  "creditNoteNumber": "CN-771",
  "reason": "Damaged packs accepted by supplier",
  "items": [
    { "purchaseOrderItemId": 91, "batchId": 133, "quantity": 2 }
  ]
}
```

Return credit is calculated from the original order line's unit cost and tax rate. If the total payment and credit later exceed the bill amount, the order shows the excess as a supplier credit rather than a negative payable.

## Compatibility, authorization, and integrity

- Existing `/api/pharmacy/inventory/receipts`, batch listing, FEFO checkout, invoice cancellation, and retail paths remain available with their current request and response behavior.
- Procurement is available only to `MEDICAL` and `PHARMACY` tenants. Reads require a valid tenant user; changes require a store admin, store manager, or inventory manager.
- Supplier, order, receipt, payment, and return lookups are tenant-scoped. The database enforces tenant-specific order numbers, invoice numbers, GRNs, and idempotency keys.
- Receiving and supplier returns lock product/batch rows and commit the aggregate product quantity, batch quantity, receipt/return record, and movement ledgers in one transaction.
- Supplier receipts create saleable batches only with a non-expired expiry date. The existing checkout continues to exclude expired and held stock.

## Accounting boundaries

- A purchase order may have one supplier invoice. Invoice amount is captured from the supplier's bill and is not automatically reconciled against an electronic invoice or external accounting system.
- Payments and supplier credits are tracked per order. This does not post to the existing customer collection/cash-handover reports or to an accounting general ledger.
- Supplier credit uses order-line unit cost plus the recorded tax rate; freight, discounts, withholding, and tax filing are not modeled.
- Supplier ordering/receipt does not transmit orders to vendors. Prescription validation, controlled-drug registers, and regulatory reporting remain separate compliance features.
