# Medical Store Workflow Priorities

This priority list reflects the backend capabilities in this repository. Priorities distinguish backend support from the screens and external integrations needed to operate the workflow.

| Priority | Workflow | Status | What remains |
|---|---|---|---|
| 1 | Pharmacy workflow screens | Frontend work required | Build procurement, stocktake, held-return inspection/release, expired disposal, replenishment recommendation, and expiry-action screens against the existing API contracts. This backend repository does not contain the medical-store frontend. |
| 2 | Supplier bill and payment reconciliation | Partially supported | Supplier invoices, payments, credits, and outstanding balances are recorded. Add reconciliation against bank statements, accounting software, and supplier statements; decide statement formats/integration first. |
| 3 | Expiry and near-expiry operations | Backend flows available; UI and notifications remain | Expired stock disposal and an assigned expiry follow-up queue are available. Add screens; scheduled or push reminders are not implemented. |
| 4 | Replenishment planning | Basic advisory available | Minimum-stock gap recommendations are available. Improve with approved sales-velocity and supplier lead-time data, open orders, pack sizes, and forecasts only when requirements are defined. Keep ordering approval with the store. |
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

## Newly delivered replenishment and expiry follow-up

- **Replenishment recommendations:** a tenant-scoped paged read endpoint lists products whose configured minimum stock exceeds current saleable, unexpired batch stock. It reports product/batch quantity consistency and suggests only the minimum-stock gap. It does not forecast demand or create purchase orders.
- **Expiry follow-up actions:** authorized inventory staff can list in-date expiry candidates, assign an operational review task to an active same-tenant inventory manager/store manager/store admin, and update it through `OPEN`, `IN_PROGRESS`, `REVIEWED`, or `CANCELLED`. The database prevents multiple active actions for the same tenant/batch; updates use a version check.
- Both flows are on-demand. No scheduler, push/email delivery, or background polling was added, keeping cloud usage and operational cost low.
- Expiry actions require Flyway migration `V48__add_pharmacy_expiry_actions.sql`. Replenishment uses existing product and batch tables.

The backend remains only part of the rollout: frontend navigation, forms, and role-aware states still need to be delivered. Bank reconciliation also remains open because the source statement formats and accounting integration are not defined. See [the procurement flow guide](./PHARMACY_SUPPLIER_PROCUREMENT_FLOW.md) for supplier purchasing and receiving, and [the frontend handoff](./FRONTEND_PHARMACY_SUPPLIER_PROCUREMENT_IMPLEMENTATION_REPORT.md) for API details.
