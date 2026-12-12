# Deploy SmartStock to DCISM

Pushes to `frontend-professor-demo` in `Jireh021426/SmartStock` run Java 21 Maven `clean verify`, followed by SSH preflight and deployment of the tested commit. A manual run with **Deploy after tests and SSH preflight pass** unchecked runs tests and preflight only.

## Production prerequisites

Before enabling the push trigger, verify that the `dcism-production` GitHub environment allows only the production branch and has no required reviewers, wait timer, or other approval rules. Preserve the existing environment secrets. Restrict production branch writes and force pushes using GitHub branch protection.

GitHub Actions uses the configured `DCISM_HOST`, `DCISM_PORT`, `DCISM_USERNAME`, `DCISM_SSH_KEY`, and `DCISM_KNOWN_HOSTS` secrets. The known-hosts entry must match `[ver.dcism.org]:22072` and use a host key fingerprint independently verified with DCISM. The workflow limits deployment to `frontend-professor-demo`. Anyone with write access who can change the workflow on that branch can exercise the deployment credential.

Sign in with your normal DCISM SSH identity. The server must have Bash, Git, curl, flock, timeout, nohup, GNU coreutils, PM2, Linux process descriptors, and Java 21 at `~/tools/java21`. The existing Git checkout at `~/smartstock.dcism.org` provides storage for detached worktrees. The worker fetches directly from the requested GitHub repository. Verify the repository and branch are accessible from DCISM, and that Maven dependencies are available. Verify free space for the staging build and several copies of the live database.

Use the existing PM2 process `smartstock`. PM2 must manage the Java process directly, or use a launcher that ends with `exec java -jar ...`. Allow enough PM2 stop time for a graceful Spring shutdown. The app must be the sole writer to its embedded H2 file. The existing launcher supplies the DCISM Spring settings, Google OAuth and administrator credentials, and port 20363.

Run from Git Bash in the repository to install the worker on a new host. This command refuses to overwrite an existing worker. For an existing host, stage the replacement separately, syntax-check it, retain the current worker, and replace it atomically under the server deployment lock after confirming no recovery journal is pending. Keep the existing forced-command key restriction. GitHub requires the versioned preflight response from the replacement worker before it can deploy.

```bash
sed 's/\r$//' tools/deployment/deploy-dcism.sh |
  ssh -p 22072 -o StrictHostKeyChecking=yes s23102230@ver.dcism.org \
  'umask 077; mkdir -p "$HOME/.local/libexec" || exit; set -C; cat > "$HOME/.local/libexec/smartstock-deploy" && chmod 700 "$HOME/.local/libexec/smartstock-deploy"'
```

On DCISM, resolve the running JAR argument against the JVM working directory and identify the actual open H2 file. Run these commands privately.

```bash
pid=$(pm2 pid smartstock)
readlink "/proc/$pid/cwd"
tr '\0' '\n' < "/proc/$pid/cmdline" | awk '$0 == "-jar" { getline; print; exit }'
readlink /proc/"$pid"/fd/* 2>/dev/null | awk '/\.mv\.db$/'
```

Create `~/smartstock-runtime/.deployment/paths.sh` with mode 600 inside an owner-only directory. Replace the sample paths with the actual canonical absolute paths. Keep this file private. If the PM2 daemon uses a custom `PM2_HOME` or user-local Node and PM2 executables, export the matching `PM2_HOME` or `PATH` here.

```bash
(
  set -euo pipefail
  umask 077
  state="$HOME/smartstock-runtime/.deployment"
  mkdir -p -m 700 -- "$state"
  set -C
  cat > "$state/paths.sh" <<'PATHS'
LIVE_JAR='/absolute/path/to/smartstock-0.0.1-SNAPSHOT.jar'
H2_FILE='/absolute/path/to/smartstock.mv.db'
PATHS
)
```

Initialize `~/smartstock-runtime/.deployment/deployed-sha` with the full commit ID that produced the current live JAR, verified against the previous deployment record or build provenance. Store it as a single newline-terminated line in the owner-only deployment directory. Use the actual deployed commit even when the production branch has moved ahead. A missing or unknown baseline blocks automated deployment.

Run `/bin/bash "$HOME/.local/libexec/smartstock-deploy" --check` on DCISM. It requires a healthy existing application and verifies the JVM opened the configured JAR and H2 paths. Keep the installed worker separate from the Git checkout and review changes before replacing it.

Use a dedicated Actions SSH key. On DCISM, set the existing Actions public key entry in `~/.ssh/authorized_keys` to the following form. Replace any unrestricted entry for that same key. Keep your separate administrative SSH key for recovery.

```text
restrict,command="/bin/bash $HOME/.local/libexec/smartstock-deploy" ssh-ed25519 <Actions public key>
```

## Schema compatibility

The worker requires the existing PM2 JVM to use `SPRING_JPA_HIBERNATE_DDL_AUTO=validate`, `SMARTSTOCK_MIGRATION_ENABLED=false`, and `SPRING_SQL_INIT_MODE=never`. Configure these in the existing private launcher and retain its database URL, credentials, OAuth settings, PM2 entry and port. Check that the effective Spring configuration has no alternate schema-generation or startup migration settings. The worker checks the effective launcher environment and rejects unsupported command-line and environment overrides. It reads credentials from the running process for the isolated schema check without printing them or passing them as arguments.

A release requiring a new schema fails the automated deployment before its JAR is installed. Handle schema changes in a separate maintenance window. Rehearse the reviewed migration on a private copy using the production H2 version and verify that both the currently deployed and candidate JARs start in validate mode on the migrated copy. Apply only the reviewed backward-compatible migration while the sole writer is stopped and after taking and checking a fresh backup. Run preflight against the resulting database before releasing the candidate.

## One-time DCISM H2 Google-link migration

This staged rollout covers the JPA changes between the pre-Google release and the reviewed deployment commit. It adds the employee Google identity, link timestamp, version and invitation columns, the audit table and its keys, the subject and email unique indexes, and the lower-case email check. It widens the legacy audit action allowlist for `EMAIL_APPROVED`, preserving existing audit entries and the order of old native enum labels. The SQL and Java verifier must run together.

On a system with the verified live commit recorded, run `bash tools/deployment/install-dcism-worker.sh` from local Git Bash with GitHub CLI authenticated and the DCISM host key already trusted. Supply the DCISM administrative password through SSH. Expect a maintenance pause while SmartStock is stopped. The installer verifies that both JARs bundle H2 2.2.224, checksums a closed H2 snapshot, rehearses the migration on a copy, and checks the candidate schema contract and administrator authentication through both JARs in validate mode. Baseline inventory reads the old database without requiring the candidate schema. The candidate contract runs after all migration statements have run against a separate copy. An unrecognized discrepancy stops rehearsal and identifies missing required objects in the private installation log. SQL failures report their phase, statement number, operation and SQLSTATE without printing H2 error messages that can include row values. If the checksummed snapshot from the reported previous attempt is still present, the installer replays it before the maintenance pause. Migration inputs use absolute remote paths and are checked immediately before Java runs. The staged SQL pathname is separate from the worker's `migration` variable, which records `SMARTSTOCK_MIGRATION_ENABLED`. Missing-file errors report the requested path, absolute resolution, Java working directory, and stack frames. The SQL input, schema manifest, verifier, and H2 driver are checked again before use. The optional Linux fixture test, `python3 tools/deployment/test-dcism-installer-linux.py <prior-jar> <candidate-jar>`, uses a temporary host directory, a synthetic H2 database, and local service doubles. It exercises the actual shell transfer stream and records no production actions. Recovery verifies the PM2-owned Java process, the backed-up JAR, and an open descriptor to the configured live H2 file, alongside HTTP health.

Only after rehearsal passes does the installer apply the same additive migration directly to the stopped live H2 file, verify all original row counts and values, and check the schema again. It leaves the live H2 file in place even if a later step fails. H2 commits schema operations individually. If a live migration is interrupted, retain the verified snapshots and investigate the private log. After correcting the cause, rerunning the installer rehearses the idempotent migration against a fresh snapshot. The installer never restores an older database. Launcher rollback restores only the prior launcher and restarts the existing application against the live file.

## Continue after the DCISM database migration

Use `bash tools/deployment/install-dcism-worker.sh --continue` when the migration and live schema contract already passed in `install-backup.wIZ3cD`. The continuation checks the saved migrated copy against the schema contract and tests both JARs while the service remains online. It verifies the currently running JAR against the previous attempt before trusting that copy. If the running JVM still needs validate-only settings, it stops PM2 for one fresh, read-only schema check and restarts with the corrected launcher. When the settings are already active, it skips that maintenance pause. The continuation does not execute migration SQL against the live database.

The installer verifies production sign-in over the canonical HTTPS endpoint before maintenance and before installing the worker. It verifies the protected Employees page with the same cookie jar and logs only the response statuses, safe redirect categories, cookie attributes, and CSRF availability. Isolated application rehearsals still authenticate over their dedicated loopback listener. No application or proxy security settings are changed to make the probe pass.

## Backup and recovery

GitHub queues production jobs without canceling a running deployment. The worker serializes server-side preflight, deployment and recovery with `flock`. It fetches the production branch before building, after building, and immediately before cutover. The tested SHA must be the current tip and descend from the last recorded deployment.

The worker builds the tested commit in a detached worktree while the existing service stays up. It saves the current JAR, stops PM2, waits for H2 to close, and saves and verifies the database backup. It starts the candidate against a read-only disposable copy on loopback with an ephemeral port. After successful Hibernate validation and a byte-for-byte comparison of the copy, the worker atomically installs the JAR and restarts the existing PM2 entry. The candidate must serve the local login endpoint, open the configured H2 file, and serve SmartStock over HTTPS at the public login endpoint.

If replacement or startup fails, the worker restores the checksummed previous JAR and confirms local recovery. It keeps the live H2 file so any sales, inventory updates, or other writes accepted before a failure remain available after rollback. The checksummed database snapshot is retained for independently managed recovery.

Logs, backups, and the recovery journal are under `~/smartstock-runtime/.deployment`. A disconnected Actions runner can leave the detached worker running. Check the private log before retrying. If the server was interrupted and the journal is still pending, sign in with the normal administrative key and run:

```bash
/bin/bash "$HOME/.local/libexec/smartstock-deploy" --recover
```

For the ERP schema sequence and a pre-cutover journal, follow the [ERP maintenance and recovery instructions](ERP-UPGRADE.md).

Do not change the configured JAR or database paths while recovery is pending. A journal written by the previous worker needs its original recovery procedure.

## Repository audit

A redacted scan covered the tracked tree and 90 commits reachable from local refs. It found historical literal H2 connection credentials in `src/main/resources/application.properties` (for example, `379bec4` and `067bc94`) and passwords labeled for the database and administrator in the historical `README.md` (`363a47f`). Confirm whether any published values were ever used on a real instance and rotate reused values. The current application reads its database and administrator passwords and Google OAuth credentials from external configuration.

The tracked `database/examples/2026-11-aljun-historical-LOCAL-ONLY.sql` fixture was introduced in `9342297` as local test data. The historical reconciliation guide describes it as an optional local database helper. It contains dated stock and debt records. The commit and guide establish its test purpose, but its origin as invented or transcribed data remains unverified. If it contains real records, remove it from the public tree and coordinate history cleanup separately. The audit found no tracked H2 database file or provider-token/private-key format matches in local refs. The old GitHub owner URL redirects to `Jireh021426` after the account rename. GitHub-only refs and copies outside the local clone were outside this audit.
