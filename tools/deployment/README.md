# Deploy SmartStock to DCISM

The workflow is manual-only for the SmartStock academic demo. It runs Java 21 Maven verification on the selected commit, then checks SSH and the server configuration. Leave the `deploy` checkbox off for the first run. That run sends only the server's `check` command and leaves the running application and its data in place. Only runs for `frontend-professor-demo` in `Jireh021426/SmartStock` can reach DCISM.

## Prepare DCISM after implementation approval

GitHub Actions uses the configured `DCISM_HOST`, `DCISM_PORT`, `DCISM_USERNAME`, `DCISM_SSH_KEY`, and `DCISM_KNOWN_HOSTS` secrets. The known-hosts entry must match `[ver.dcism.org]:22072` and use a host key fingerprint independently verified with DCISM. The workflow limits deployment to `frontend-professor-demo`. Anyone with write access who can change the workflow on that branch can exercise the deployment credential.

Sign in with your normal DCISM SSH identity. The server must have Bash, Git, curl, flock, timeout, nohup, GNU coreutils, PM2, Linux process descriptors, and Java 21 at `~/tools/java21`. The existing Git checkout at `~/smartstock.dcism.org` provides storage for detached worktrees. The worker fetches directly from the requested GitHub repository. Verify the repository and branch are accessible from DCISM, and that Maven dependencies are available. Verify free space for the staging build and several copies of the live database.

Use the existing PM2 process `smartstock`. PM2 must manage the Java process directly, or use a launcher that ends with `exec java -jar ...`. Allow enough PM2 stop time for a graceful Spring shutdown. The app must be the sole writer to its embedded H2 file. The existing launcher supplies the DCISM Spring settings, Google OAuth and administrator credentials, and port 20363.

Run from Git Bash in the repository to install the worker. This command refuses to overwrite an existing worker.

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

Run `/bin/bash "$HOME/.local/libexec/smartstock-deploy" --check` on DCISM. It requires a healthy existing application and verifies the JVM opened the configured JAR and H2 paths. Keep the installed worker separate from the Git checkout and review changes before replacing it.

Use a dedicated Actions SSH key. On DCISM, set the existing Actions public key entry in `~/.ssh/authorized_keys` to the following form. Replace any unrestricted entry for that same key. Keep your separate administrative SSH key for recovery.

```text
restrict,command="/bin/bash $HOME/.local/libexec/smartstock-deploy" ssh-ed25519 <Actions public key>
```

## Run the first deployment

1. After approval, publish the reviewed workflow to the deployment branch. GitHub requires it on the repository's default branch before manual dispatch is available. [GitHub manual workflow runs](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow)
2. Open **Actions → Deploy SmartStock to DCISM → Run workflow**, select `frontend-professor-demo`, and leave `deploy` unchecked. Confirm Maven verification and the GitHub runner's SSH preflight pass.
3. Ask demo users to pause edits during the first cutover. Dispatch again with `deploy` checked. Confirm the deployment and verify normal login and application access.
4. After a successful trial, enable deployment on pushes by adding this alongside `workflow_dispatch`. The existing branch restriction, Maven test gate, SSH preflight and deployment locks apply to push runs.

```yaml
  push:
    branches: [frontend-professor-demo]
```

## Backup and recovery

The worker checks that the approved SHA is still the branch tip before and after building its JAR in a detached worktree. If the branch advances, the worker skips cutover. GitHub serializes deployment jobs and DCISM serializes deployment, preflight and recovery with `flock`.

After the build, the worker backs up the live JAR. It stops PM2 and checks that H2 is closed before copying and verifying the database. It replaces the JAR atomically and restarts the existing PM2 entry with its stored environment. Successful startup requires HTTP 200 from `http://127.0.0.1:20363/login` and the expected Java process with the live H2 file open.

On failure, the worker stops the candidate before restoring the previous JAR and pre-cutover H2 snapshot. If the candidate started, its database is saved separately for reconciliation of any writes accepted during startup. Keep traffic paused during cutover to avoid needing that reconciliation.

Private logs, backups, and any pending recovery journal are under `~/smartstock-runtime/.deployment`. A disconnected Actions runner can leave the detached server worker running. Check its private log before retrying. After an interrupted worker, preflight requires recovery before another deployment. Sign in with your normal key and run:

```bash
/bin/bash "$HOME/.local/libexec/smartstock-deploy" --recover
```

Keep the same configured JAR and database paths during recovery. If recovery fails, retain the journal and backups and inspect the private worker and PM2 logs. Keep a separate backup for disk or host loss.

## Repository audit

A redacted scan covered the tracked tree and 90 commits reachable from local refs. It found historical literal H2 connection credentials in `src/main/resources/application.properties` (for example, `379bec4` and `067bc94`) and passwords labeled for the database and administrator in the historical `README.md` (`363a47f`). Confirm whether any published values were ever used on a real instance and rotate reused values. The current application reads its database and administrator passwords and Google OAuth credentials from external configuration.

The tracked `database/examples/2026-11-aljun-historical-LOCAL-ONLY.sql` fixture was introduced in `9342297` as local test data. The historical reconciliation guide describes it as an optional local database helper. It contains dated stock and debt records. The commit and guide establish its test purpose, but its origin as invented or transcribed data remains unverified. If it contains real records, remove it from the public tree and coordinate history cleanup separately. The audit found no tracked H2 database file or provider-token/private-key format matches in local refs. The old GitHub owner URL redirects to `Jireh021426` after the account rename. GitHub-only refs and copies outside the local clone were outside this audit.
