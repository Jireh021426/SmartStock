# SmartStock ERP installation and recovery

The upgrade overlays the existing Java 21 and Spring Boot project and assumes Phase 1 is installed. It adds an H2 migration without changing the GitHub Actions workflow, SSH configuration, PM2 process, server port, or runtime. A push to the production branch can start the existing deployment workflow. Run the fixture rehearsal and complete schema maintenance before releasing that branch.

## Install and verify locally

Extract `SmartStock-Remaining-Upgrades.zip` into a clean copy of the Phase 1 repository, preserving its paths. Inspect the changes before overwriting local modifications.

~~~powershell
$env:JAVA_HOME = 'C:/Program Files/Java/jdk-21.0.12.1'
mvn clean verify
node --check tools/test-erp-layout.cjs
node --check tools/deployment/test-erp-migration.cjs
$chromium = Join-Path $env:LOCALAPPDATA 'ms-playwright/chromium-1248/chrome-win64/chrome.exe'
node tools/test-erp-layout.cjs target/smartstock-0.0.1-SNAPSHOT.jar $chromium
~~~

Build the installed Phase 1 source in a separate checkout and retain its JAR. Verify the source baseline against the version actually installed. The ERP rehearsal uses a synthetic file database created by that JAR, H2 2.2.224, and loopback listeners.

~~~powershell
$h2 = Join-Path $env:USERPROFILE '.m2/repository/com/h2database/h2/2.2.224/h2-2.2.224.jar'
node tools/deployment/test-erp-migration.cjs <Phase-1-JAR> target/smartstock-0.0.1-SNAPSHOT.jar $h2
~~~

Replace the angle-bracketed path before running the command. This exports the Phase 1 and candidate Hibernate schemas to SQL scripts and creates only disposable fixture databases. Rehearsal checks H2 backup and restore, migration repeatability, data fingerprints for all original rows, candidate keys and indexes, and read-only Hibernate validation with both JARs.

For production alignment, repeat the rehearsal with an authorized, closed production snapshot outside the repository. Supply the database credentials privately through the environment. The runner makes its own private working copy and keeps the input untouched. The temporary working directory contains database material, so keep it under the production data retention and access policy.

~~~bash
node tools/deployment/test-erp-migration.cjs "$PHASE1_JAR" "$CANDIDATE_JAR" "$SMARTSTOCK_H2_JAR" \
  --snapshot /absolute/private/path/closed-production-snapshot.mv.db
~~~

## Recover a retained deployment before releasing ERP

The deployment worker tests the candidate against a read-only snapshot of the current H2 schema before replacing the live JAR. Commit `40058a8f72c13cde1a5476072734e1d4d97ae0ed` reproduced a missing `INDEPENDENT_DELIVERY_DISPATCH.ALLOCATED_COST` column on the original Phase 1 fixture. DCISM reported the same first schema mismatch. Recovery and preflight are complete, so the next step is a production-snapshot rehearsal. Leave the installed worker in place.

From an authenticated administrative SSH session, inspect the `pending` journal, its canonical backup directory, marker files, SHA, checksums, and schema probe log. Read the PM2-managed JVM's JAR and database paths through `/proc` and compare the live JAR hash to the retained JAR. Keep environment variables and transaction data out of terminal output. A public HTTP 200 is insufficient to establish which JAR or H2 file is serving production.

The read-only inspector is available from the local repository.

~~~bash
ssh -T -p 22072 -o StrictHostKeyChecking=yes s23102230@ver.dcism.org /bin/bash -s \
  < tools/deployment/inspect-dcism-recovery.sh
~~~

For an authenticated connection that a later local command can reuse, open a master from Git Bash using your administrative credentials.

~~~bash
ssh -M -fN -S "$HOME/.ssh/smartstock-admin.sock" -o StrictHostKeyChecking=yes \
  -p 22072 s23102230@ver.dcism.org
~~~

The supported operation is `/bin/bash "$HOME/.local/libexec/smartstock-deploy" --recover`. The updated worker checks the retained JAR, leaves the previous JAR running when a pre-cutover failure occurs and that JAR is already healthy, and tracks the verified Java process even when a PM2 launcher wraps it. Post-cutover recovery verifies the retained archive and restores only the previous JAR. Confirm the existing H2 backup before recovery and preserve the current database. A verified H2 database may contain transactions accepted after the retained backup.

After recovery, run the worker with `--check` and confirm the recorded deployed SHA. Do not start the normal deploy command while the schema is still at Phase 1. Rehearse the additive ERP migration against a fresh isolated snapshot of the current production database before applying it in an authorized maintenance window.

For two closed copies, compare every existing table and its original column projections without printing row data. The comparison also checks retention of original table, column, primary/foreign key, and index signatures.

~~~bash
"$JAVA_HOME/bin/java" -cp "$SMARTSTOCK_H2_JAR" tools/deployment/H2DeploymentMigration.java compare \
  /absolute/private/path/baseline.mv.db /absolute/private/path/migrated.mv.db
~~~

## Candidate schema scope

The Phase 1 to `43adfd7e62375f693a9bceb7189bdbfb1dc2cc20` schema delta covers eight new tables and new fields in supplier terms, location stock versions, physical audits, independent deliveries, sale snapshots and retry keys, closing review history, and employee remittance review access. The [schema inventory](ERP-SCHEMA-INVENTORY.md) lists the model signatures and the additional migration constraints. The compatibility check uses the actual snapshot, since existing installations can differ from a database generated by the Phase 1 model.

## DCISM production rehearsal record

The closed production snapshot at `backup.voOJAB/database.mv.db` and its retained JAR passed their original checksums before and after the rehearsal. The live JAR matched the retained `26a70414256114c9157c2bb21cd73190c8884afa` JAR. The retained schema lacked the expected 154 candidate signatures. Both ERP migrations ran twice on a private restored copy. All original values and row counts in 21 tables matched, model signatures and migration-specific indexes and domain checks passed, and both the stable and candidate JARs started in read-only Hibernate validation mode. The live release SHA stayed at `26a7041` and deployment preflight passed again. The Linux maintenance wrapper also backed up and restored the private production copy, verified the archive checksum, and preserved the same 21 tables.

The verified candidate, SQL, and maintenance helpers are staged privately on DCISM. Use these values in the maintenance commands below after separate authorization.

~~~bash
stage="$HOME/smartstock-runtime/.deployment/erp-rehearsal.i2yQL3za"
cd "$stage"
export SMARTSTOCK_H2_JAR="$stage/BOOT-INF/lib/h2-2.2.224.jar"
export CANDIDATE_MODEL_DB="$stage/smartstock-erp-migration-2cjYzM/candidate_model.mv.db"
sha256sum --check <<'SHA256'
af1b5a0701b763e55b89088e346168f38e61018f58b55bf93dc05fc78cfac9d3  target/smartstock-0.0.1-SNAPSHOT.jar
fcb9154f6c2f8907ecd293dc8d1c07d754db3e454d5f885221f0ca771cf3bda3  database/migrations/2026-12-12_dcism_h2_erp_controls.sql
c7708fd7033156016f584b44f719faa224f963a7433a565e55fc2f6a9fa198c1  database/migrations/2026-12-12_dcism_h2_erp_loss_domains.sql
SHA256
~~~

The live database is newer than the retained snapshot. Allow approximately 2?5 minutes to stop PM2, obtain and verify a fresh closed backup, and restart the stable release if taking the backup separately. The actual migration window also needs time for the migration and both comparisons. Use the fresh backup as the pre-migration comparison baseline. The retained rehearsal snapshot is for compatibility evidence.

## Authorized production schema migration on 2026-12-13

The maintenance lock was held from before the PM2 stop through the stable restart. The fresh closed backup was `$HOME/smartstock-runtime/.deployment/erp-backups/smartstock-20261212T160949Z.zip`. H2 restored that checksummed archive to its adjacent `.restore` directory. The fresh rehearsal verified both JARs in read-only validate mode and proved migration repeatability before any live DDL was applied. Both live migrations ran successfully. The post-migration comparison preserved all original values and row counts in 21 tables, and the candidate model structures, migration-specific indexes, and loss-domain checks matched.

The PM2 stop was requested at 00:09:48 PHT. The stable release served its loopback login again at 00:10:46 PHT, 58 seconds later, and deployment preflight passed after releasing the lock. The database now has the ERP schema. Do not repeat the maintenance stop for this release unless a new migration is required.

## H2 schema maintenance on DCISM

Use H2 2.2.224, the private database credentials, the configured canonical absolute H2 base path without the `.mv.db` suffix, and the existing DCISM deployment lock. Start by reading `tools/deployment/README.md`. Confirm the one-time Google-link migration and the installed Phase 1 schema are already in place. Apply `2026-12-12_dcism_h2_erp_controls.sql` followed by `2026-12-12_dcism_h2_erp_loss_domains.sql` from `database/migrations`. Both are additive and can be rerun. The second preserves the inventory-loss cause and status domains from the candidate Hibernate model.

During a separately authorized maintenance window, obtain the existing worker lock at `$HOME/smartstock-runtime/.deployment/lock`, confirm no recovery journal is pending, and stop the sole PM2 writer. Confirm H2 is closed before opening the file from maintenance. Keep the shell and lock open for the complete operation. For scheduled jobs, hold the deployment lock as well as the wrapper's per-backup lock. Never enable H2 remote or mixed access just to schedule backups.

~~~bash
state="$HOME/smartstock-runtime/.deployment"
test -d "$state" || exit 1
exec 9>"$state/lock"
flock -n 9 || exit 1
test ! -e "$state/pending" && test ! -L "$state/pending" || exit 1
source "$state/paths.sh"
test "$H2_FILE" = "$HOME/smartstock-runtime/data/smartstock-demo-v2.mv.db" || exit 1
pm2 stop smartstock 9>&-
~~~

After confirming the app has stopped and the database file is closed, run the backup and restore drill.

~~~bash
export JAVA_HOME="$HOME/tools/java21"
: "${SMARTSTOCK_H2_JAR:?Use the verified H2 driver from the staged candidate}"
export SMARTSTOCK_BACKUP_DIR="$state/erp-backups"
export SMARTSTOCK_BACKUP_RETENTION_DAYS=30
export SMARTSTOCK_MAINTENANCE_JDBC_URL="jdbc:h2:file:${H2_FILE%.mv.db};IFEXISTS=TRUE"
# Load SMARTSTOCK_DB_USER and SMARTSTOCK_DB_PASSWORD from the private maintenance environment.
archive=$(bash tools/deployment/h2-erp-maintenance.sh backup)
restore_dir="${archive%.zip}.restore"
bash tools/deployment/h2-erp-maintenance.sh restore "$archive" "$restore_dir"
~~~

Check both JARs against a separate restored fixture before modifying the stopped production database. Set `CANDIDATE_MODEL_DB` to the `candidate_model.mv.db` in the successful rehearsal directory. Keep the production database closed while running the two read-only comparisons. Set `SMARTSTOCK_MAINTENANCE_JDBC_URL` back to the verified production base path for the final, separately authorized schema maintenance command.

~~~bash
bash tools/deployment/h2-erp-maintenance.sh migrate database/migrations/2026-12-12_dcism_h2_erp_controls.sql
bash tools/deployment/h2-erp-maintenance.sh migrate database/migrations/2026-12-12_dcism_h2_erp_loss_domains.sql
bash tools/deployment/h2-erp-maintenance.sh verify
"$JAVA_HOME/bin/java" -cp "$SMARTSTOCK_H2_JAR" tools/deployment/H2DeploymentMigration.java compare \
  "$restore_dir/recovered.mv.db" "$H2_FILE"
"$JAVA_HOME/bin/java" -cp "$SMARTSTOCK_H2_JAR" tools/deployment/H2DeploymentMigration.java compare-schema \
  "$CANDIDATE_MODEL_DB" "$H2_FILE"
~~~

H2 commits DDL statements individually. If interrupted, retain and verify the archive, identify the failure, and rehearse again before repeating against production. Do not drop columns or recreate the database. Restart the existing release in validate-only mode after verifying compatibility. Run the worker preflight after releasing the maintenance lock.

~~~bash
pm2 restart smartstock 9>&-
curl --fail --silent --show-error --retry 15 --retry-delay 2 http://127.0.0.1:20363/login >/dev/null
exec 9>&-
/bin/bash "$HOME/.local/libexec/smartstock-deploy" --check
~~~

Release only after schema migration, preflight, and separate deployment authorization. A push to the production branch starts the workflow. For a separately authorized manual rerun, verify that the branch still points to the approved release commit before dispatching the workflow.

~~~bash
# Set APPROVED_RELEASE to the reviewed full release SHA.
test "$(gh api repos/Jireh021426/SmartStock/git/ref/heads/frontend-professor-demo --jq .object.sha)" \
  = "$APPROVED_RELEASE" || exit 1
gh workflow run deploy.yml --repo Jireh021426/SmartStock --ref frontend-professor-demo -f deploy=true
~~~

## Backups and rollback

- The shell wrapper uses owner-only storage, H2 `BACKUP TO`, SHA-256 sidecars, and configurable retention using `SMARTSTOCK_BACKUP_RETENTION_DAYS`. Store protected off-host copies separately under the business backup policy.
- For embedded production H2, schedule the wrapper only inside an approved maintenance window with the sole writer stopped, the deployment lock held, and verified restart on completion. No scheduler is installed by this upgrade. On a separately managed H2 TCP environment, an authorized maintenance connection can run the supported online backup without copying the live MVStore.
- Retain the prior verified JAR. For application rollback, use the existing worker recovery process and keep the live database with any writes made after cutover. The migration is additive and the Phase 1 fixture is used to validate compatibility.
- For database restoration, restore to a new private directory, verify the checksum and H2 contents, compare business records, and retain the live file. Moving a recovered database into service requires a separately authorized outage and reconciliation of transactions accepted after the backup.

### Schedule an approved backup window

For a private Linux rehearsal or a separately managed H2 TCP environment, create an owner-only wrapper with the same credential sourcing and paths as manual maintenance. Use the existing deployment lock so a scheduled backup cannot overlap a release.

~~~bash
#!/usr/bin/env bash
set -euo pipefail
umask 077
set -a
source "$HOME/.config/smartstock/erp-backup.env"
set +a
exec flock -n "$HOME/smartstock-runtime/.deployment/lock" \
  /bin/bash "$HOME/smartstock-maintenance/tools/deployment/h2-erp-maintenance.sh" backup
~~~

Ensure the private configuration contains the H2 URL with `IFEXISTS=TRUE`, the database credentials, the Java and H2 JAR paths, the private backup dir, and the retention period. The scheduler example runs at 02:30 server-local time and appends to a pre-created owner-only log.

~~~cron
30 2 * * * /bin/bash "$HOME/.local/bin/smartstock-backup" >> "$HOME/.local/state/smartstock/backup.log" 2>&1
~~~

On DCISM's embedded database, schedule this command as part of a separate maintenance job that already owns the deployment lock, stops PM2, waits for the JVM and H2 writer to exit, and restarts the app after verification. In that case call the maintenance script directly inside the job to avoid attempting to acquire the same lock twice.

## Opening balances and operational rules

- Record documented legacy unpaid supplier balances through **Supplier Payables**. Old stock receipts never create obligations automatically. Record cash-paid deliveries as cash and record credit only where the supplier invoice supports it.
- Use **Inventory Lots** to add acquisition details to existing stock from documents. Undocumented inventory remains untracked and sales identify the weight costed using the legacy estimate. The lot warning period is configurable with `SMARTSTOCK_STOCK_LOT_WARNING_DAYS`. A demand forecast does not establish a storage life.
- Configure `SMARTSTOCK_TREASURY_START_DATE` as an ISO date for the first day whose verified remittances are managed by this treasury ledger. Reconcile offline deposits and reserved amounts against source documents first. If the setting is blank, all recorded verified receipts are eligible. Deposits and settlements funded through a reserve consume the original source balance.
- Administrators can grant and revoke remittance review for individual active auditors on the Employees page. Managers and administrators retain their existing role-based access. The built-in administrator account keeps the existing read-only remittance behavior and cannot stand in for a database reviewer.
- Sensitive stock-out submissions go through Inventory Adjustments. Approval checks independent identity, stock version, and pending audit state. Link an existing approved physical audit when classifying a variance it already posted.
- Daily stock closing applies to a company stall, product, and business date. Approval requires a matching count and blocks unresolved collection, transfer and audit issues unless the reviewer explicitly records an exception. Reopening records actor, reason, and timestamp. The finance link provides company-wide daily net results because operating expenses have no stall allocation in the current schema.
