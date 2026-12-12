# SmartStock ERP upgrade progress

Phase 1 baseline `26a7041` on `frontend-professor-demo`. The work extends the existing SmartStock application. This session did not push a release, change the DCISM database, or restart production services.

## Feature checklist

- [x] Supplier payable creation from explicitly marked credit deliveries, supplier terms, invoice and delivery references, documented opening obligations, monthly statements, aging, purchase history, settlements, CSV export, and print styles.
- [x] Financial period reporting, receivables and payables, remittance discrepancies, verified funding, deposits, reserves, and reserve-funded supplier settlements. Source locking and reference constraints protect against double allocation. Cash availability reports verified treasury funds separately from profit.
- [x] Supplier acquisition lots, FIFO costs on new sales, ordinary transfers and returns, independent-stall delivery costing, available lots, inventory age, expiration, movement history, and documented opening reconciliation.
- [x] Inventory loss and adjustment review, including the older batch stock-out entry point. Reviewed adjustments preserve actor, reviewer, evidence, weight, cost, and linked audit details. Audit-linked requests avoid a second deduction.
- [x] Atomic audit submissions and review, individual decisions, stale-count detection, duplicate batches, shortage and excess totals, and estimated or posted loss.
- [x] Stock closing at stall/product/date level, financial and inventory reconciliation views, required exception review, and authorized reopening with a retained reason.
- [x] Exception and notification center with investigation notes, history, severity filters, pagination, role filtering, and personal read status. Signals include unverified or discrepant remittances, overdue supplier balances, delayed or discrepant transfers, missing closings, negative stock, unexplained losses, below-cost sales, unusual discounts, similar sales, transaction volume, repeated closing reopenings, and denied adjustment requests.
- [x] Dashboard financial indicators, gross profit by product and location, supplier activity, and forecast sample thresholds, observed weekly range, and weekday estimates where supported. Existing chart types are preserved.
- [x] Server-side audit and finance authorizations, individual auditor remittance permission, protected security activity, login monitoring, new sale retry protection, and transaction and database constraints.
- [x] Additive H2 migration, supported backup and restore tooling, local test runners, and installation and rollback documentation.
- [ ] Live operating configuration and release approval remain with the operator.

## Known limitations and outstanding operational checks

- The enforced close is scoped to the stall, product, and business date. Finance shows company-wide expense and net results because existing expenses have no stall attribution. There is no separate global day lock or general reversal engine.
- Historical acquisition details, invoices, manually deposited funds, and production stall identities require supporting business records. The application does not infer them. Set the treasury start date before release if earlier verified remittances were managed outside the new treasury ledger. Preserve Aljun as a company stock location and confirm the live assignment in preflight.
- Employee-pattern and duplicate-sale alerts are heuristics. Investigation history is retained when staff record an investigation action. The forecast reports observed variation and supported weekday averages without estimating a product storage life.
- The current treasury records each bank allocation from a single verified remittance and payment channel. Reserve-funded settlements link to one reserve. Offline disbursements are recorded as external funds.
- Mobile checks cover the listed routes and widths in a Chromium administrator session. Production handsets, real GCash transactions, and an offline/PWA workflow are outside that run.
- Windows has no Linux distribution configured in this workspace. Shell syntax is checked locally and the H2 archive/restore mechanism is exercised with Java. Test the deployment lock, Linux owner permissions, scheduler, and retention policy in the private DCISM rehearsal environment before enabling scheduled backups.

## Migration and installation

Use `database/migrations/2026-12-12_dcism_h2_erp_controls.sql` after the existing Phase 1 and Google-link schema prerequisites. Existing historical records and costs are retained. See `tools/deployment/ERP-UPGRADE.md` for commands and maintenance sequencing. The migration and backup runs use disposable fixture files.

## Verification

- Java 21 `mvn clean verify` passed all 239 tests with zero failures, errors, or skips on the build immediately before the final remittance notification permission adjustment.
- The final source passed a clean 63-test run of the ERP, authorization, and remittance history integration classes. The only source delta from the full run is the notification permission change and its integration test coverage. The packaged source and SQL match this final targeted build.
- Chromium passed 90 page checks across 320, 375, 390, 412, 430, 768, 1024, 1366, and 1920 pixels using the final JAR.
- The final H2 2.2.224 rehearsal backed up and restored a database generated by the Phase 1 JAR, applied the migration twice, retained the seed supplier, and started both JARs with Hibernate validation against the migrated copy.
- JavaScript syntax passed for 19 scripts and Git Bash passed shell syntax for the maintenance wrapper.
- The operational checks that still require a private Linux/DCISM rehearsal are listed above.

## Modified and new files

~~~text
A	CODEX-PROGRESS.md
A	database/migrations/2026-12-12_dcism_h2_erp_controls.sql
M	src/main/java/com/smartstock/config/NavigationModelAdvice.java
M	src/main/java/com/smartstock/config/SecurityConfig.java
M	src/main/java/com/smartstock/controller/DailyStockClosingController.java
M	src/main/java/com/smartstock/controller/EmployeeController.java
A	src/main/java/com/smartstock/controller/FinanceController.java
M	src/main/java/com/smartstock/controller/InventoryController.java
A	src/main/java/com/smartstock/controller/InventoryLossController.java
A	src/main/java/com/smartstock/controller/NotificationController.java
M	src/main/java/com/smartstock/controller/OperationalAlertAdvice.java
M	src/main/java/com/smartstock/controller/PhysicalStockAuditController.java
M	src/main/java/com/smartstock/controller/RemittanceController.java
M	src/main/java/com/smartstock/controller/SalesController.java
A	src/main/java/com/smartstock/controller/StockLotController.java
A	src/main/java/com/smartstock/controller/SupplierPayableController.java
M	src/main/java/com/smartstock/model/BatchDeliveryForm.java
M	src/main/java/com/smartstock/model/DailyStockClosing.java
M	src/main/java/com/smartstock/model/Employee.java
M	src/main/java/com/smartstock/model/IndependentDeliveryDispatch.java
A	src/main/java/com/smartstock/model/InventoryLossRequest.java
M	src/main/java/com/smartstock/model/LocationInventory.java
M	src/main/java/com/smartstock/model/MovementForm.java
A	src/main/java/com/smartstock/model/OperationalExceptionEvent.java
M	src/main/java/com/smartstock/model/PhysicalStockAudit.java
M	src/main/java/com/smartstock/model/Remittance.java
A	src/main/java/com/smartstock/model/RemittanceAllocation.java
M	src/main/java/com/smartstock/model/Sale.java
M	src/main/java/com/smartstock/model/SaleForm.java
A	src/main/java/com/smartstock/model/SecurityActivity.java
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
M	src/main/java/com/smartstock/repository/RemittanceRepository.java
M	src/main/java/com/smartstock/repository/SaleRepository.java
A	src/main/java/com/smartstock/repository/SecurityActivityRepository.java
A	src/main/java/com/smartstock/repository/StockLotEntryRepository.java
A	src/main/java/com/smartstock/repository/StockLotRepository.java
M	src/main/java/com/smartstock/repository/StockMovementRepository.java
M	src/main/java/com/smartstock/repository/StockTransferRepository.java
A	src/main/java/com/smartstock/repository/SupplierPayableRepository.java
M	src/main/java/com/smartstock/repository/SupplierRepository.java
A	src/main/java/com/smartstock/repository/SupplierSettlementRepository.java
A	src/main/java/com/smartstock/service/BusinessDayGuard.java
M	src/main/java/com/smartstock/service/DailyStockClosingService.java
M	src/main/java/com/smartstock/service/DashboardForecastService.java
M	src/main/java/com/smartstock/service/EmployeeService.java
M	src/main/java/com/smartstock/service/IndependentStallService.java
A	src/main/java/com/smartstock/service/InventoryLossService.java
M	src/main/java/com/smartstock/service/InventoryService.java
A	src/main/java/com/smartstock/service/OperationalExceptionService.java
M	src/main/java/com/smartstock/service/PhysicalStockAuditService.java
M	src/main/java/com/smartstock/service/RemittanceService.java
M	src/main/java/com/smartstock/service/ReportService.java
M	src/main/java/com/smartstock/service/SalesService.java
A	src/main/java/com/smartstock/service/SecurityActivityService.java
A	src/main/java/com/smartstock/service/StockLotService.java
M	src/main/java/com/smartstock/service/StockTransferService.java
A	src/main/java/com/smartstock/service/SupplierPayableService.java
M	src/main/java/com/smartstock/service/TransferResolutionService.java
A	src/main/java/com/smartstock/service/TreasuryService.java
A	src/main/resources/static/css/control-workspace.css
M	src/main/resources/static/js/enhancements.js
M	src/main/resources/templates/audits.html
M	src/main/resources/templates/batch-delivery-form.html
M	src/main/resources/templates/daily-closing.html
M	src/main/resources/templates/dashboard.html
M	src/main/resources/templates/employees.html
A	src/main/resources/templates/finance.html
M	src/main/resources/templates/fragments/navigation.html
A	src/main/resources/templates/inventory-loss.html
A	src/main/resources/templates/notifications.html
M	src/main/resources/templates/sale-form.html
A	src/main/resources/templates/stock-lots.html
A	src/main/resources/templates/supplier-payables.html
M	src/test/java/com/smartstock/DailyStockClosingTest.java
A	src/test/java/com/smartstock/ErpControlIntegrationTest.java
A	src/test/java/com/smartstock/ErpMigrationTest.java
M	src/test/java/com/smartstock/HttpRoleAuthorizationTest.java
M	src/test/java/com/smartstock/RemittanceVerificationTest.java
M	src/test/java/com/smartstock/SupplierStockInIntegrationTest.java
A	tools/deployment/ERP-UPGRADE.md
A	tools/deployment/H2ErpMaintenance.java
A	tools/deployment/h2-erp-maintenance.sh
A	tools/deployment/test-erp-migration.cjs
A	tools/test-erp-layout.cjs
~~~
