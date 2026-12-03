# Medical Store Workflow Priorities

This priority list reflects the backend capabilities in this repository. Priorities distinguish backend support from the screens and external integrations needed to operate the workflow.

| Priority | Workflow | Status | What remains |
|---|---|---|---|
| 1 | Procurement, stocktake, and customer-return screens | Frontend work required | Build screens that call the existing procurement APIs and the new batch stocktake and held-return inspection APIs. This backend repository does not contain the medical-store frontend. |
| 2 | Supplier bill and payment reconciliation | Partially supported | Supplier invoices, payments, credits, and outstanding balances are recorded. Add reconciliation against bank statements, accounting software, and supplier statements. |
| 3 | Expiry and near-expiry operations | Backend disposal flow added; UI and reminders remain | Expired batches now have a dedicated, idempotent disposal record. Add the expired-stock screen, scheduled reminders, and staff assignment. |
| 4 | Replenishment planning | Not implemented | Recommend purchase quantities using sales velocity, minimum stock, supplier lead time, and available saleable batches. Keep ordering approval with the store. |
| 5 | Prescription and controlled-medicine compliance | Not implemented | Confirm local legal requirements, then add prescription capture/validation, restricted-product permissions, registers, and required reports. |
| 6 | Multi-branch stock transfers | Not implemented | Add a transfer request, dispatch, receipt, and in-transit ledger that preserves batch and expiry identity across stores. |

## Highest-priority backend work delivered

The two top operational gaps that could be completed inside this backend repository are implemented:

1. **Batch stocktake and reconciliation.** An authorized stock manager submits counted quantities for existing batches with the expected system quantities. The backend rejects stale counts, stores the count and reason, and updates batch stock, product totals, and both stock ledgers in one transaction. Repeating the same request with the same idempotency key does not apply the adjustment again.
2. **Customer-return inspection and release.** Returned stock remains held and unavailable for sale. An authorized staff member records the actual manufacturer batch, expiry, inspected quantity, and inspection note. Only that quantity is transferred to a verified saleable batch; product totals and the customer refund record are not changed.

The new APIs are under `/api/pharmacy/inventory`:

- `POST /stocktakes` with an `Idempotency-Key`
- `GET /stocktakes` and `GET /stocktakes/{id}`
- `GET /held-customer-returns`
- `POST /batches/{id}/release-customer-return` with an `Idempotency-Key`
- `POST /batches/{id}/dispose-expired` and `GET /expired-disposals`

## Newly delivered expiry-safety flow

Authorized inventory staff can record disposal only when a batch expiry date is before today. The transaction verifies product/batch totals, records the approved disposal method and reason, reduces batch and product quantities, writes both existing inventory ledgers, and uses an idempotency key to prevent duplicate disposal on retries. This does not implement a legal disposal policy, automatic reminders, or supplier credits; use the supplier-return workflow when medicine is returned to a vendor.

These are backend capabilities; user-facing navigation and forms still need to be added by the frontend team. See [the procurement flow guide](./PHARMACY_SUPPLIER_PROCUREMENT_FLOW.md) for supplier purchasing and receiving.
