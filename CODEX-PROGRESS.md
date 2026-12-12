# SmartStock ERP checkpoint

Paused at the user's request on 2026-12-12. Work is saved in the existing workspace on `frontend-professor-demo`. The Phase 1 comparison point is `26a7041`. The branch tip at checkpoint creation was `48c655d`, with additional working-tree changes and the layout runner listed below. Preserve both the branch commits and the working tree when resuming. No production migration, deployment, or service restart was performed by this session.

## Completed implementations

- [x] Supplier payables from explicitly marked credit delivery batches, with supplier payment terms, due dates, invoice and delivery references, duplicate payable protection, and atomic stock receipt and payable creation.
- [x] Documented opening payables, partial and full settlements, duplicate payment-reference protection per payable, monthly balances, overdue days, CSV statements, print styles, and side-by-side purchase price history.
- [x] Finance workspace with period sales, collections, COGS, profit and expenses, current receivables and payables, remittance discrepancies, and bank-deposit and supplier-reserve history. Allocations lock the source remittance and enforce the verified channel balance.
- [x] Lot ledger integrated with supplier deliveries, sales, independent-stall dispatches, transfers, returns, and transfer discrepancies. Tracked stock keeps acquisition costs and dates. Opening inventory requires supporting evidence. Historical cost records remain intact.
- [x] Dedicated inventory adjustments with cause, evidence, optional lot and prior approved audit, independent review, stale-stock checks, and financial impact. Audit-linked requests classify a posted variance without deducting it again.
- [x] Phase 1 audit extensions for grouped submissions, retries, batch and individual review, balance versions, and estimated and posted shortage impacts.
- [x] Product/location/day stock write guard after closing approval, with manager or administrator reopening and retained actor, time, and reason.
- [x] Role-filtered notification center with unread counts, investigation notes, filters, pagination, and resolution history for active exceptions. Dashboard forecast now withholds sparse product forecasts and labels demand coverage separately from expiration.

## Partial implementation and remaining tasks

- [ ] Resolve and rerun the latest FIFO return integration test. The test asserts 2 kg on the first stall lot after transferring 3 kg and returning 1 kg. The ledger shows 1 kg in that first lot. The two 2 kg receipts cost PHP 190 and 220 per kg. Review and assert both remaining stall positions and their total before validating the subsequent FIFO sale assertion.
- [ ] Complete company-stall daily financial and stock reconciliation. The current write guard is per stall/product/date. Missing pieces include day-level closing status, required remittance and transfer reconciliation, documented exception authorization, and full opening/transfer/return/expense/net-profit closeout. Review correction and reversal coverage.
- [ ] Reconcile treasury opening balances and distinguish previously allocated historical receipts where external evidence exists. Complete source-linked supplier disbursements and reserve consumption, and review aging buckets and any remaining receipt-entry or cash-purchase reporting gaps.
- [ ] Review the older manual stock-out path for approval bypass, audit linkage and duplicate loss controls. Expand lot movement and valuation views. Legacy untracked stock without acquisition evidence retains the existing cost estimate during post-upgrade depletion, with the legacy weight captured on applicable sales.
- [ ] Expand exception detection beyond the implemented remittance, stock, transfer, below-cost, similar-sale, missing closing, and overdue supplier checks. Remaining coverage includes unusual discounts, repeated corrections, unauthorized attempts, broader employee patterns, and investigation access after source alerts clear.
- [ ] Finish dashboard stall and product profitability, supplier performance, reliable seasonal forecasting, role-specific shortcuts, login activity monitoring, and broader audit trails. Existing charts and security rules were preserved.
- [ ] Run Chromium viewport verification and address any failures. Complete remaining mobile target checks, searchable controls, and loading or confirmation behavior. No PWA or offline transaction synchronization was added.
- [ ] Rehearse SQL and maintenance scripts against a full representative Phase 1 fixture using the old and candidate JARs in Hibernate validate mode. Test scheduled backup and retention on a Linux fixture. Finish deployment, rollback and installation documentation, then generate the requested changed-files ZIP after verification. No ZIP was produced at this checkpoint.

## Database migration status

The additive migration is `database/migrations/2026-12-12_dcism_h2_erp_controls.sql`. Its fixture test ran it twice, checked that historical sale cost and stock weight survived, verified no opening payables were invented, and restored a supported H2 backup produced during that test. A full Phase 1 schema compatibility run, Linux script test and production rehearsal are still pending. The new H2 maintenance helper and shell wrapper are saved in `tools/deployment`. Use a fresh private fixture for the next rehearsal. The existing DCISM deployment workflow was left in place.

## Test results

| Run | Result |
| --- | --- |
| Early supplier stock-in and admin sales tests, Java 21 | 17 passed |
| Maven `clean verify`, Java 21, earlier snapshot | 233 passed, zero failures, errors or skips. JAR packaged. The snapshot predates the latest audit, notification, and dedicated ERP verification changes. |
| Latest targeted run, Java 21 | 18 tests, one failure and zero errors. All 14 supplier integration tests and the migration-and-restore test passed. Concurrent bank allocation and atomic batch-audit tests passed. |
| JavaScript syntax | 17 application scripts and the layout runner passed `node --check` during this session. |
| Browser layout and production-schema validation | Pending. |

The current failure is `ErpControlIntegrationTest.fifoCostSurvivesTransferAndReturn` at line 96, where the first stall lot is 1 kg and the assertion expects 2 kg. Earlier failures involving immutable-list null checking and mixed-case fixture employee usernames were corrected and rerun. Logs remain in the Windows temporary directory as `smartstock-erp-targeted.log`, `smartstock-erp-verify.log`, and `smartstock-erp-final-targeted.log`. No ERP Maven or browser process was running when checked.

## Resume instructions

1. Open PowerShell in this SmartStock workspace. Keep the saved working tree. Run `git status -sb`, `git diff --check`, and `git diff --name-status 26a7041` to confirm the files.
2. Review the failing FIFO assertion and rerun the three ERP test classes. Then rerun the full suite on the latest snapshot.

   ```powershell
   $env:JAVA_HOME = 'C:/Program Files/Java/jdk-21.0.12.1'
   mvn -o "-Dmaven.repo.local=$env:USERPROFILE/.m2/repository" verify '-Dtest=ErpControlIntegrationTest,ErpMigrationTest,SupplierStockInIntegrationTest'
   mvn -o "-Dmaven.repo.local=$env:USERPROFILE/.m2/repository" clean verify
   ```

3. After a verified JAR exists, run the layout test with Node 24 and local Chromium. The runner uses a disposable loopback server, in-memory H2 and synthetic credentials.

   ```powershell
   node --check tools/test-erp-layout.cjs
   $chromium = Join-Path $env:LOCALAPPDATA 'ms-playwright/chromium-1248/chrome-win64/chrome.exe'
   node tools/test-erp-layout.cjs target/smartstock-0.0.1-SNAPSHOT.jar $chromium
   ```

4. On a private Phase 1 fixture, review `tools/deployment/README.md`, configure the test-only H2 maintenance environment, and run `bash tools/deployment/h2-erp-maintenance.sh backup`, `restore <archive.zip> <new-private-directory>`, and `migrate database/migrations/2026-12-12_dcism_h2_erp_controls.sql` with the destination set to the restored fixture. Check both application versions in validate mode. Keep all fixture databases and archives outside Git.
5. Resume the remaining checklist only after the user asks to continue. The production branch is configured to deploy on push. Leave deployment and production migration for a separate authorized release step.

## Modified and new files since Phase 1

The first column is the Git status relative to `26a7041`. `??` identifies a new file in the working tree at checkpoint creation.

~~~text
A	database/migrations/2026-12-12_dcism_h2_erp_controls.sql
M	src/main/java/com/smartstock/config/SecurityConfig.java
M	src/main/java/com/smartstock/controller/DailyStockClosingController.java
A	src/main/java/com/smartstock/controller/FinanceController.java
A	src/main/java/com/smartstock/controller/InventoryLossController.java
A	src/main/java/com/smartstock/controller/NotificationController.java
M	src/main/java/com/smartstock/controller/PhysicalStockAuditController.java
A	src/main/java/com/smartstock/controller/StockLotController.java
A	src/main/java/com/smartstock/controller/SupplierPayableController.java
M	src/main/java/com/smartstock/model/BatchDeliveryForm.java
M	src/main/java/com/smartstock/model/DailyStockClosing.java
M	src/main/java/com/smartstock/model/IndependentDeliveryDispatch.java
A	src/main/java/com/smartstock/model/InventoryLossRequest.java
M	src/main/java/com/smartstock/model/LocationInventory.java
M	src/main/java/com/smartstock/model/MovementForm.java
A	src/main/java/com/smartstock/model/OperationalExceptionEvent.java
M	src/main/java/com/smartstock/model/PhysicalStockAudit.java
A	src/main/java/com/smartstock/model/RemittanceAllocation.java
M	src/main/java/com/smartstock/model/Sale.java
A	src/main/java/com/smartstock/model/StockLot.java
A	src/main/java/com/smartstock/model/StockLotEntry.java
M	src/main/java/com/smartstock/model/StockMovement.java
M	src/main/java/com/smartstock/model/Supplier.java
A	src/main/java/com/smartstock/model/SupplierPayable.java
A	src/main/java/com/smartstock/model/SupplierSettlement.java
M	src/main/java/com/smartstock/repository/DailyStockClosingRepository.java
A	src/main/java/com/smartstock/repository/InventoryLossRequestRepository.java
A	src/main/java/com/smartstock/repository/OperationalExceptionEventRepository.java
M	src/main/java/com/smartstock/repository/PhysicalStockAuditRepository.java
A	src/main/java/com/smartstock/repository/RemittanceAllocationRepository.java
M	src/main/java/com/smartstock/repository/SaleRepository.java
A	src/main/java/com/smartstock/repository/StockLotEntryRepository.java
A	src/main/java/com/smartstock/repository/StockLotRepository.java
A	src/main/java/com/smartstock/repository/SupplierPayableRepository.java
M	src/main/java/com/smartstock/repository/SupplierRepository.java
A	src/main/java/com/smartstock/repository/SupplierSettlementRepository.java
A	src/main/java/com/smartstock/service/BusinessDayGuard.java
M	src/main/java/com/smartstock/service/DailyStockClosingService.java
M	src/main/java/com/smartstock/service/DashboardForecastService.java
M	src/main/java/com/smartstock/service/IndependentStallService.java
A	src/main/java/com/smartstock/service/InventoryLossService.java
M	src/main/java/com/smartstock/service/InventoryService.java
A	src/main/java/com/smartstock/service/OperationalExceptionService.java
M	src/main/java/com/smartstock/service/PhysicalStockAuditService.java
M	src/main/java/com/smartstock/service/SalesService.java
A	src/main/java/com/smartstock/service/StockLotService.java
M	src/main/java/com/smartstock/service/StockTransferService.java
A	src/main/java/com/smartstock/service/SupplierPayableService.java
M	src/main/java/com/smartstock/service/TransferResolutionService.java
A	src/main/java/com/smartstock/service/TreasuryService.java
A	src/main/resources/static/css/control-workspace.css
M	src/main/resources/templates/audits.html
M	src/main/resources/templates/batch-delivery-form.html
M	src/main/resources/templates/daily-closing.html
M	src/main/resources/templates/dashboard.html
A	src/main/resources/templates/finance.html
M	src/main/resources/templates/fragments/navigation.html
A	src/main/resources/templates/inventory-loss.html
A	src/main/resources/templates/notifications.html
A	src/main/resources/templates/stock-lots.html
A	src/main/resources/templates/supplier-payables.html
M	src/test/java/com/smartstock/DailyStockClosingTest.java
A	src/test/java/com/smartstock/ErpControlIntegrationTest.java
A	src/test/java/com/smartstock/ErpMigrationTest.java
M	src/test/java/com/smartstock/HttpRoleAuthorizationTest.java
M	src/test/java/com/smartstock/SupplierStockInIntegrationTest.java
A	tools/deployment/H2ErpMaintenance.java
A	tools/deployment/h2-erp-maintenance.sh
A	tools/test-erp-layout.cjs
??	CODEX-PROGRESS.md
~~~
