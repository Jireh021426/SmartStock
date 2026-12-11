#!/usr/bin/env bash
set -euo pipefail
umask 077

repo=Jireh021426/SmartStock
branch=frontend-professor-demo
revision=3cb94e780b38073cf87725506910cddb8a3304e6
worker_hash=e53d820ae48b7653ffae3ded32fd399dab4111190bdf1bbdd0a747f8254aa7d5
script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
root=$(git -C "$script_dir" rev-parse --show-toplevel)
blob="$revision:tools/deployment/deploy-dcism.sh"
local_migration_sql="$script_dir/../../database/migrations/2026-12-12_dcism_h2_google_link.sql"
migration_tool="$script_dir/H2DeploymentMigration.java"
schema_contract="$script_dir/dcism-h2-candidate-schema.txt"

fail() { printf '%s\n' "$*" >&2; exit 1; }
resume_mode=false
case "${1:-}" in
    "") [[ $# == 0 ]] || fail "Usage: $0 [--continue]" ;;
    --continue) [[ $# == 1 ]] || fail "Usage: $0 [--continue]"; resume_mode=true ;;
    *) fail "Usage: $0 [--continue]" ;;
esac

assert_tip() {
    local tip
    tip=$(gh api "repos/$repo/branches/$branch" --jq .commit.sha)
    [[ "$tip" == "$revision" ]] || fail "The production branch no longer points to the reviewed installer commit."
}

assert_tip
policy=$(gh api "repos/$repo/environments/dcism-production" \
    --jq '(.deployment_branch_policy.custom_branch_policies == true) and (([.protection_rules[].type] - ["branch_policy"]) | length == 0)')
[[ "$policy" == true ]] || fail "Production environment must use branch policies without approval gates."
branches=$(gh api "repos/$repo/environments/dcism-production/deployment-branch-policies" \
    --jq '[.branch_policies[] | [.name,.type]] | . == [["frontend-professor-demo","branch"]]')
[[ "$branches" == true ]] || fail "Production environment does not exclusively allow frontend-professor-demo."

actual=$(git -C "$root" show "$blob" | sha256sum)
[[ "${actual%% *}" == "$worker_hash" ]] || fail "The pinned worker checksum does not match."
git -C "$root" show "$blob" | bash -n

if [[ "$resume_mode" == true ]]; then
    printf '%s\n' "Continuation verifies the migrated copy and HTTPS login before any restart. It does not apply schema changes."
else
    printf '%s\n' "A maintenance pause is required to rehearse against a consistent H2 snapshot."
    printf '%s\n' "The additive migration is applied only if the schema needs it and both rehearsals succeed."
fi
if [[ -v DCISM_LIVE_SHA ]]; then
    baseline=$DCISM_LIVE_SHA
else
    IFS= read -r -p 'Verified live commit SHA (Enter to use an existing verified server record): ' baseline </dev/tty
fi
[[ -z "$baseline" || "$baseline" =~ ^[0-9a-f]{40}$ ]] || fail "Expected a full lowercase commit SHA."

send_installer() {
    local migration_hash tool_hash contract_hash
    migration_hash=$(sha256sum < "$local_migration_sql")
    tool_hash=$(sha256sum < "$migration_tool")
    contract_hash=$(sha256sum < "$schema_contract")
    printf 'revision=%q\nworker_hash=%q\nbaseline=%q\nmigration_hash=%q\ntool_hash=%q\ncontract_hash=%q\nresume_mode=%q\n' \
        "$revision" "$worker_hash" "$baseline" "${migration_hash%% *}" "${tool_hash%% *}" "${contract_hash%% *}" "$resume_mode"
    cat <<'REMOTE_BOOTSTRAP'
set -euo pipefail
umask 077
dir="$HOME/.local/libexec"
state="$HOME/smartstock-runtime/.deployment"
[[ -d "$dir" && -O "$dir" && ! -L "$dir" ]]
[[ -d "$state" && -O "$state" && ! -L "$state" && "$(stat -c '%a' "$state")" == 700 ]]
payload=$(mktemp "$dir/smartstock-install.XXXXXX")
chmod 700 "$payload"
cat > "$payload" <<'REMOTE_INSTALLER'
REMOTE_BOOTSTRAP
    cat <<'REMOTE_BODY'
set -euo pipefail
umask 077
export LC_ALL=C
revision=$1
worker_hash=$2
baseline=$3
migration_hash=$4
tool_hash=$5
contract_hash=$6
resume_mode=$7
dir="$HOME/.local/libexec"
worker="$dir/smartstock-deploy"
old_backup="$dir/smartstock-deploy.backup-20261211-104050"
state="$HOME/smartstock-runtime/.deployment"
install_dir=$(mktemp -d "$dir/smartstock-staging.XXXXXX")
staged="$install_dir/worker"
cat > "$staged" <<'PINNED_WORKER'
REMOTE_BODY
    git -C "$root" show "$blob"
    cat <<'REMOTE_BODY'
PINNED_WORKER
readonly migration_sql_path="$install_dir/google-link.sql"
migration_tool="$install_dir/H2DeploymentMigration.java"
schema_contract="$install_dir/candidate-schema.txt"
cat > "$migration_sql_path" <<'GOOGLE_MIGRATION_SQL'
REMOTE_BODY
    cat -- "$local_migration_sql"
    cat <<'REMOTE_BODY'
GOOGLE_MIGRATION_SQL
cat > "$migration_tool" <<'H2_MIGRATION_TOOL'
REMOTE_BODY
    cat -- "$migration_tool"
    cat <<'REMOTE_BODY'
H2_MIGRATION_TOOL
cat > "$schema_contract" <<'CANDIDATE_SCHEMA'
REMOTE_BODY
    cat -- "$schema_contract"
    cat <<'REMOTE_BODY'
CANDIDATE_SCHEMA
stage=transfer
set_stage() { stage=$1; printf '[stage] %s\n' "$stage"; }
fail() { printf '[failed] %s: %s\n' "$stage" "$*" >&2; exit 1; }
set_stage transfer
actual=$(sha256sum -- "$staged")
[[ "${actual%% *}" == "$worker_hash" ]] || fail "Transferred worker checksum mismatch."
bash -n "$staged"
actual=$(sha256sum < "$migration_sql_path")
[[ "${actual%% *}" == "$migration_hash" ]] || fail "Transferred migration checksum mismatch."
actual=$(sha256sum < "$migration_tool")
[[ "${actual%% *}" == "$tool_hash" ]] || fail "Transferred migration verifier checksum mismatch."
actual=$(sha256sum < "$schema_contract")
[[ "${actual%% *}" == "$contract_hash" ]] || fail "Transferred schema contract checksum mismatch."
printf '[stage] transfer: verified pinned worker and local SQL, Java verifier, and schema manifest\n'
set_stage runtime-precheck

# Use the pinned worker's own settings, lock, and schema probe without running any deploy action.
helper="$install_dir/schema-functions"
awk '
    /^# The SSH key is restricted/ { skip = 1; next }
    /^exec 9>/ { skip = 0; lock = 1 }
    /^if \[\[ "\$1" == --recover \]\]; then/ { end = 1; exit }
    !skip { print }
    END { if (!lock || !end) exit 1 }
' "$staged" > "$helper"
bash -n "$helper"
[[ ! -L "$state/lock" ]] || fail "Unsafe deployment lock."
source "$helper"
fail() { printf '[failed] %s: %s\n' "$stage" "$*" >&2; exit 1; }

# Reuse the pinned credential reader and its override checks. The transition only
# tolerates the two missing settings; all other validation stays in force.
transition_reader="$install_dir/transition-settings"
awk '
    /^read_runtime_settings\(\) \{/ { active=1; print "read_transition_settings() {"; next }
    active && /^    \[\[ "\$ddl" == validate/ {
        print "    [[ ( -z \"$ddl\" || \"$ddl\" == validate ) && \"$migration\" == false && ( -z \"$sql_init\" || \"$sql_init\" == never ) &&";
        changed=1; next
    }
    active { print }
    active && /^}/ { exit }
    END { if (!changed) exit 1 }
' "$helper" > "$transition_reader"
bash -n "$transition_reader"
source "$transition_reader"

credential_fingerprint() {
    local pid entry client= secret=
    pid=$(pm2_command pid smartstock) || return 1
    [[ "$pid" =~ ^[1-9][0-9]*$ ]] || return 1
    while IFS= read -r -d '' entry; do
        case "$entry" in
            SMARTSTOCK_GOOGLE_CLIENT_ID=?*) client=${entry#*=} ;;
            SMARTSTOCK_GOOGLE_CLIENT_SECRET=?*) secret=${entry#*=} ;;
        esac
    done <"/proc/$pid/environ"
    [[ ( -n "$client" && -n "$secret" ) || ( -z "$client" && -z "$secret" ) ]] || return 1
    printf '%s\0' "$db_user" "$db_password" "$admin_password" "$client" "$secret" | sha256sum
}

find_private_launcher() {
    pm2_command jlist | node -e '
        let input = "";
        process.stdin.on("data", chunk => input += chunk);
        process.stdin.on("end", () => {
            try {
                const list = JSON.parse(input);
                const matches = list.filter(p => p.name === "smartstock");
                if (matches.length !== 1) process.exit(1);
                const cfg = matches[0].pm2_env;
                const home = process.env.HOME + "/";
                function launcher(config) {
                    const target = config.pm_exec_path;
                    if (typeof target !== "string") return null;
                    if (target.startsWith(home)) return target;
                    if (/^\/(?:usr\/)?bin\/(?:ba)?sh$/.test(target) &&
                        Array.isArray(config.args) && config.args.length === 1 &&
                        typeof config.args[0] === "string" && config.args[0].startsWith(home))
                        return config.args[0];
                    return null;
                }
                const path = launcher(cfg);
                if (cfg.exec_mode !== "fork_mode" || !path ||
                    list.filter(p => launcher(p.pm2_env) === path).length !== 1) process.exit(1);
                process.stdout.write(path);
            } catch { process.exit(1); }
        });
    '
}

[[ ! -e "$pending" && ! -L "$pending" ]] || fail "A recovery journal is pending."
for file in "$worker" "$old_backup"; do
    [[ -f "$file" && -O "$file" && ! -L "$file" ]] || fail "Unsafe worker or backup file."
done
if ! cmp -s -- "$worker" "$staged"; then
    cmp -s -- "$worker" "$old_backup" || fail "The installed worker differs from the known legacy backup."
fi
if [[ -e "$deployed_sha" || -L "$deployed_sha" ]]; then
    [[ -f "$deployed_sha" && -O "$deployed_sha" && ! -L "$deployed_sha" ]] || fail "Unsafe deployed commit record."
    read -r previous_sha < "$deployed_sha"
    [[ -z "$baseline" || "$baseline" == "$previous_sha" ]] || fail "Verified SHA disagrees with the server record."
else
    previous_sha=$baseline
fi
[[ "$previous_sha" =~ ^[0-9a-f]{40}$ ]] || fail "A verified SHA of the live JAR is required."

java_version=$("$JAVA_HOME/bin/java" -version 2>&1) || fail "The DCISM Java executable is unavailable."
[[ "$java_version" =~ version\ \"21[.\"] ]] || fail "The worker requires Java 21."
healthy && public_healthy || fail "The current SmartStock release did not pass health checks."
transition_needed=false
launcher=
if ! read_runtime_settings; then
    read_transition_settings ||
        fail "The running JVM has unexpected schema settings, configuration overrides, or missing credentials."
    transition_needed=true
    launcher=$(find_private_launcher) || fail "Could not identify a dedicated PM2 shell launcher for SmartStock."
    [[ -f "$launcher" && -O "$launcher" && ! -L "$launcher" &&
        "$launcher" == "$(realpath -e -- "$launcher")" &&
        "$(stat -c '%a' -- "$launcher")" =~ ^[0-7][0145][0145]$ ]] ||
        fail "The PM2 launcher is not an account-owned regular file with safe permissions."
    IFS= read -r shebang < "$launcher"
    case "$shebang" in
        '#!/bin/bash'|'#!/bin/sh'|'#!/usr/bin/bash'|'#!/usr/bin/env bash'|'#!/usr/bin/env sh') ;;
        *) fail "The PM2 entry must point to a dedicated shell launcher before it can be changed safely." ;;
    esac
    bash -n "$launcher"
fi
original_credentials=$(credential_fingerprint) ||
    fail "Could not verify the running JVM credential configuration."
fetch_tip() {
    timeout 120s git -C "$project" fetch --no-tags --no-recurse-submodules "$repository" "refs/heads/$branch" >&2 &&
        git -C "$project" rev-parse --verify 'FETCH_HEAD^{commit}'
}
[[ "$(fetch_tip)" == "$revision" ]] || fail "DCISM production branch tip differs from the reviewed commit."
git -C "$project" merge-base --is-ancestor "$previous_sha" "$revision" ||
    fail "The reviewed commit does not descend from the verified live commit."

build=$(mktemp -d "$state/install-build.XXXXXX")
backup=$(mktemp -d "$state/install-backup.XXXXXX")
verify_execution_files() {
    local artifact
    for artifact in "$migration_sql_path" "$schema_contract" "$migration_tool" "$h2_jar" "$@"; do
        if [[ "$artifact" != /* || ! -f "$artifact" || ! -r "$artifact" || ! -s "$artifact" || -L "$artifact" ]]; then
            printf '[failed] %s: cannot open verified input %q (cwd %q)\n' "$stage" "$artifact" "$PWD" >&2
            return 1
        fi
    done
    local actual
    actual=$(sha256sum < "$migration_sql_path") && [[ "${actual%% *}" == "$migration_hash" ]] || return 1
    actual=$(sha256sum < "$schema_contract") && [[ "${actual%% *}" == "$contract_hash" ]] || return 1
    actual=$(sha256sum < "$migration_tool") && [[ "${actual%% *}" == "$tool_hash" ]] || return 1
    actual=$(sha256sum < "$h2_jar") && [[ "${actual%% *}" == "$h2_driver_hash" ]] || return 1
}

run_h2_migration() (
    verify_execution_files "$1" "$2" || return 1
    printf '[stage] %s: verified SQL, manifest, Java source, H2 driver and database inputs (cwd %q)\n' "$stage" "$PWD"
    export SMARTSTOCK_DB_USER="$db_user" SMARTSTOCK_DB_PASSWORD="$db_password"
    exec timeout 8m "$JAVA_HOME/bin/java" -cp "$h2_jar" "$migration_tool" migrate "$1" "$2" "$migration_sql_path"
)

inspect_baseline() (
    verify_execution_files "$1" || return 1
    export SMARTSTOCK_DB_USER="$db_user" SMARTSTOCK_DB_PASSWORD="$db_password"
    exec timeout 8m "$JAVA_HOME/bin/java" -cp "$h2_jar" "$migration_tool" baseline "$1"
)

verify_schema_contract() (
    verify_execution_files "$1" || return 1
    export SMARTSTOCK_DB_USER="$db_user" SMARTSTOCK_DB_PASSWORD="$db_password"
    exec timeout 90s "$JAVA_HOME/bin/java" -cp "$h2_jar" "$migration_tool" "${2:-contract}" "$1" "$schema_contract"
)

verify_admin_on() (
    export SMARTSTOCK_ADMIN_PASSWORD="$admin_password"
    exec timeout 55s "$JAVA_HOME/bin/java" -cp "$h2_jar" "$migration_tool" auth "$1"
)

verify_production_admin() (
    export SMARTSTOCK_ADMIN_PASSWORD="$admin_password"
    exec timeout 75s "$JAVA_HOME/bin/java" -cp "$h2_jar" "$migration_tool" auth-https https://smartstock.dcism.org
)

verify_migrated_application() {
    local app=$1 probe_log=$2 database=$3 probe process deadline port outcome=startup-not-ready
    probe=$(mktemp -d "$build/probe.XXXXXX") || return 1
    cp -- "$database" "$probe/database.mv.db" || return 1
    (
        cd "$probe" || exit 1
        local exported
        for exported in $(compgen -e); do
            case "$exported" in PATH|HOME|LANG|JAVA_HOME) ;; *) unset "$exported" 2>/dev/null || true ;; esac
        done
        export SMARTSTOCK_ADMIN_PASSWORD="$admin_password"
        export SPRING_DATASOURCE_USERNAME="$db_user" SPRING_DATASOURCE_PASSWORD="$db_password"
        exec timeout --kill-after=5s 180s "$JAVA_HOME/bin/java" -jar "$app" \
            "--spring.datasource.url=jdbc:h2:file:$probe/database;IFEXISTS=TRUE;ACCESS_MODE_DATA=r" \
            --spring.config.location=classpath:/application.properties \
            --spring.jpa.hibernate.ddl-auto=validate --spring.sql.init.mode=never \
            --smartstock.migration.enabled=false --server.address=127.0.0.1 --server.port=0
    ) >"$probe_log" 2>&1 9>&- &
    process=$!
    deadline=$((SECONDS + 115))
    while kill -0 "$process" 2>/dev/null && ((SECONDS < deadline)); do
        if grep -Fq 'Started SmartStockApplication' "$probe_log"; then
            port=$(sed -n 's/.*Tomcat started on port \([0-9][0-9]*\).*/\1/p' "$probe_log" | tail -n 1)
            outcome=loopback-port-not-reported
            if [[ "$port" =~ ^[0-9]+$ ]]; then
                outcome=administrator-authentication-failed
                if verify_admin_on "$port" >>"$probe_log" 2>&1; then outcome=healthy; fi
            fi
            break
        fi
        sleep 1
    done
    kill -TERM "$process" 2>/dev/null || true
    wait "$process" || true
    if [[ "$outcome" == healthy ]] && ! cmp -s -- "$database" "$probe/database.mv.db"; then
        outcome=read-only-copy-changed
    fi
    if [[ "$outcome" != healthy ]]; then
        printf '[failed] %s: %s. Private log: %s\n' "$stage" "$outcome" "$probe_log" >&2
        return 1
    fi
    rm -f -- "$probe/database.mv.db" "$probe/database.trace.db" && rmdir -- "$probe"
}

read_recovery_identity() {
    local cwd executable argument jar_path fd target
    recovery_pid=unavailable
    recovery_process=unverified
    recovery_jar=unverified
    recovery_database=unverified
    local pid
    pid=$(pm2_command pid smartstock 2>/dev/null) || return 1
    [[ "$pid" =~ ^[1-9][0-9]*$ && -O "/proc/$pid" && -r "/proc/$pid/cmdline" ]] || return 1
    recovery_pid=$pid
    executable=$(readlink -- "/proc/$pid/exe") || return 1
    if [[ "${executable##*/}" != java ]]; then
        recovery_process=not-direct-java
        return 1
    fi
    recovery_process=direct-java
    cwd=$(readlink -- "/proc/$pid/cwd") || return 1
    while IFS= read -r -d '' argument; do
        [[ "$argument" == -jar ]] || continue
        IFS= read -r -d '' jar_path || return 1
        [[ "$jar_path" == /* ]] || jar_path="$cwd/$jar_path"
        if [[ "$(realpath -e -- "$jar_path")" == "$LIVE_JAR" ]] &&
                cmp -s -- "$LIVE_JAR" "$backup/application.jar"; then
            recovery_jar=matches-backup
        else
            recovery_jar=does-not-match
        fi
        break
    done <"/proc/$pid/cmdline"
    recovery_database=expected-file-not-open
    for fd in "/proc/$pid"/fd/*; do
        target=$(readlink -- "$fd" 2>/dev/null) || continue
        if [[ "$target" == "$H2_FILE" && "$fd" -ef "$H2_FILE" ]]; then
            recovery_database=expected-file-open
            break
        fi
    done
    [[ "$recovery_jar" == matches-backup ]]
}

recover_current_application() {
    local command_result=0 http_status deadline previous= consecutive=0 authenticated=
    set_stage recovery-restart
    pm2_command restart smartstock >/dev/null || command_result=$?
    deadline=$((SECONDS + 240))
    while ((SECONDS < deadline)); do
        http_status=$(curl --silent --noproxy '*' --max-time 5 --output /dev/null \
            --write-out '%{http_code}' "$health_url") || http_status=unavailable
        if read_recovery_identity && [[ "$http_status" == 200 ]]; then
            # A login page may be served without opening a database connection.
            # Authenticate only after the PM2 JVM and original JAR have been verified.
            if [[ "$recovery_database" != expected-file-open && "$authenticated" != "$recovery_pid" ]]; then
                if verify_production_admin >>"$backup/recovery-auth.log" 2>&1; then
                    authenticated=$recovery_pid
                    read_recovery_identity || true
                fi
            fi
            if [[ "$recovery_jar" == matches-backup && "$recovery_database" == expected-file-open ]]; then
                if [[ "$previous" != "$recovery_pid" ]]; then consecutive=0; fi
                previous=$recovery_pid
                consecutive=$((consecutive + 1))
                if ((consecutive >= 2)); then
                    printf '[stage] recovery-verified: PM2 PID %s; original JAR and live H2 verified; HTTP 200\n' "$recovery_pid"
                    return 0
                fi
            else
                consecutive=0
            fi
        else
            consecutive=0
        fi
        sleep 3
    done
    printf '[failed] recovery-verification: restart exit %s; HTTP %s; PM2 PID %s; process %s; original JAR %s; live H2 %s\n' \
        "$command_result" "$http_status" "$recovery_pid" "$recovery_process" "$recovery_jar" "$recovery_database" >&2
    return 1
}

restart_required=false
launcher_changed=false
cleanup() {
    local status=$?
    if ((status != 0)); then printf '[failed] installer stopped at stage %s (exit %s)\n' "$stage" "$status" >&2; fi
    trap - EXIT
    trap '' HUP INT TERM
    local can_restart=true
    if [[ "$launcher_changed" == true ]]; then
        if ! (cd "$backup" && sha256sum --status -c launcher.checksum) ||
                ! replace_file "$backup/launcher.before" "$launcher" "$backup/launcher.before" ||
                ! sync -f -- "${launcher%/*}"; then
            printf 'Could not restore the prior launcher. The private backup was retained.\n' >&2
            can_restart=false
            status=1
        fi
    fi
    if [[ "$restart_required" == true && "$can_restart" == true ]]; then
        recover_current_application || status=1
    fi
    if [[ -d "$build/source" ]]; then
        git -C "$project" worktree remove --force "$build/source" >&2 || status=1
    fi
    local probe
    for probe in "$build"/probe.*; do
        [[ -d "$probe" ]] || continue
        rm -f -- "$probe/database.mv.db" "$probe/database.trace.db"
        rmdir -- "$probe" || status=1
    done
    rm -f -- "$build/h2-2.2.224.jar"
    rmdir -- "$build" || status=1
    exit "$status"
}
trap cleanup EXIT
trap 'exit 1' HUP INT TERM

printf '[stage] backup directory: %s\n' "$backup"
set_stage build-candidate
git -C "$project" worktree add --detach "$build/source" "$revision" >&2
[[ "$(git -C "$build/source" rev-parse HEAD)" == "$revision" ]]
if ! (cd "$build/source" && timeout 25m bash mvnw --batch-mode --no-transfer-progress -DskipTests clean package) \
        >"$backup/build.log" 2>&1; then
    fail "Candidate build failed. Inspect the private build.log in $backup."
fi
candidate="$build/source/target/smartstock-0.0.1-SNAPSHOT.jar"
[[ -s "$candidate" ]] || fail "Candidate JAR is missing."
jar tf "$candidate" | awk '/^BOOT-INF\/classes\// { found=1 } END { exit !found }'

# The currently running JVM was identified by both its JAR path and opened H2 file.
cp -p -- "$LIVE_JAR" "$backup/application.jar"
cmp -s -- "$LIVE_JAR" "$backup/application.jar"
printf '%s\n' "$previous_sha" > "$backup/previous-sha"
if [[ "$transition_needed" == true ]]; then
    cp -p -- "$launcher" "$backup/launcher.before"
    cmp -s -- "$launcher" "$backup/launcher.before"
    (cd "$backup" && sha256sum launcher.before > launcher.checksum && sha256sum --status -c launcher.checksum)
    {
        IFS= read -r first_line
        printf '%s\n' "$first_line"
        printf '%s\n' 'export SPRING_JPA_HIBERNATE_DDL_AUTO=validate' 'export SPRING_SQL_INIT_MODE=never'
        cat
    } < "$backup/launcher.before" > "$backup/launcher.after"
    bash -n "$backup/launcher.after"
fi
sync -f -- "$backup"

h2_entry=BOOT-INF/lib/h2-2.2.224.jar
for app in "$backup/application.jar" "$candidate"; do
    jar tf "$app" | awk -v expected="$h2_entry" '
        /^BOOT-INF\/lib\/h2-[0-9].*\.jar$/ { count++; if ($0 == expected) match_found=1 }
        END { exit !(count == 1 && match_found) }
    ' || fail "Both JARs must bundle exactly H2 2.2.224."
done
(cd "$build" && jar xf "$candidate" "$h2_entry" && mv -- "$h2_entry" h2-2.2.224.jar && rmdir BOOT-INF/lib BOOT-INF)
readonly h2_jar="$build/h2-2.2.224.jar"
actual=$(sha256sum < "$h2_jar")
readonly h2_driver_hash="${actual%% *}"

set_stage authenticated-https-before-maintenance
verify_production_admin || fail "Administrator authentication over production HTTPS failed. No maintenance was started."

take_live_snapshot() {
    set_stage consistent-live-snapshot
    restart_required=true
    stop_application || fail "PM2 did not stop or H2 is still open."
    cp -p -- "$H2_FILE" "$backup/database.mv.db"
    cmp -s -- "$H2_FILE" "$backup/database.mv.db"
    (cd "$backup" && sha256sum application.jar database.mv.db > checksums && sha256sum --status -c checksums)
    sync -f -- "$backup"
    set_stage baseline-integrity
    inspect_baseline "$backup/database.mv.db" >"$backup/baseline-integrity.log" 2>&1 ||
        fail "Could not read the original rows. See baseline-integrity.log."
    cat "$backup/baseline-integrity.log"
}

verify_both_releases() {
    local database=$1
    set_stage current-jar-authenticated-rehearsal
    verify_migrated_application "$backup/application.jar" "$backup/current-schema-probe.log" "$database" ||
        fail "Current JAR did not pass migrated schema and authentication checks."
    set_stage candidate-jar-authenticated-rehearsal
    verify_migrated_application "$candidate" "$backup/candidate-schema-probe.log" "$database" ||
        fail "Candidate did not pass migrated schema and authentication checks."
}

if [[ "$resume_mode" == true ]]; then
    set_stage continuation-rehearsal
    previous="$state/install-backup.wIZ3cD"
    saved_copy="$previous/migrated-rehearsal.mv.db"
    [[ -d "$previous" && -O "$previous" && ! -L "$previous" &&
        -f "$saved_copy" && -O "$saved_copy" && ! -L "$saved_copy" && ! "$saved_copy" -ef "$H2_FILE" &&
        -f "$previous/application.jar" && -O "$previous/application.jar" && ! -L "$previous/application.jar" ]] ||
        fail "The retained migrated rehearsal and prior JAR are required for continuation."
    (cd "$previous" && grep -E '^[0-9a-f]{64} [ *]application\.jar$' checksums | sha256sum --status -c -) &&
        cmp -s -- "$previous/application.jar" "$backup/application.jar" ||
        fail "The running release differs from the JAR recorded in the previous attempt."
    rehearsal="$backup/migrated-rehearsal.mv.db"
    cp -- "$saved_copy" "$rehearsal"
    cmp -s -- "$saved_copy" "$rehearsal" || fail "Could not verify the retained rehearsal copy."
    verify_schema_contract "$rehearsal" ready || fail "The retained rehearsal does not have the complete Google-link schema."
    verify_both_releases "$rehearsal"
    [[ "$(fetch_tip)" == "$revision" ]] || fail "The production branch advanced during rehearsal."
    if [[ "$transition_needed" == true ]]; then
        take_live_snapshot
        set_stage verify-existing-live-schema
        verify_schema_contract "$backup/database.mv.db" ready ||
            fail "The live snapshot is not fully migrated. Continuation does not perform schema changes."
        database_is_closed && cmp -s -- "$H2_FILE" "$backup/database.mv.db" &&
            cmp -s -- "$LIVE_JAR" "$backup/application.jar" ||
            fail "The live database or JAR changed during snapshot verification."
    fi
    printf '[stage] continuation: no live migration required\n'
else
# Reproduce the reported attempt while the live service remains running.
reported="$state/install-backup.r8gtfD"
reported_baseline="$reported/database.mv.db"
if [[ -d "$reported" && -O "$reported" && ! -L "$reported" &&
      -f "$reported_baseline" && -O "$reported_baseline" && ! -L "$reported_baseline" && ! "$reported_baseline" -ef "$H2_FILE" ]] &&
        (cd "$reported" && grep -E '^[0-9a-f]{64} [ *]database\.mv\.db$' checksums | sha256sum --status -c -); then
    set_stage prior-attempt-evidence
    old_rehearsal="$reported/migrated-rehearsal.mv.db"
    if [[ -f "$old_rehearsal" && -O "$old_rehearsal" && ! -L "$old_rehearsal" && ! "$old_rehearsal" -ef "$H2_FILE" ]]; then
        if cmp -s -- "$reported_baseline" "$old_rehearsal"; then
            printf '[stage] previous rehearsal copy is byte-identical to its baseline; no persisted migration was observed\n'
        elif verify_schema_contract "$old_rehearsal" >"$backup/prior-rehearsal-contract.log" 2>&1; then
            printf '[stage] previous rehearsal copy already satisfies the candidate schema contract\n'
        else
            printf '[stage] previous rehearsal copy differs from baseline but does not satisfy the candidate contract\n'
        fi
    else
        printf '[stage] no retained rehearsal copy was found for the previous attempt\n'
    fi
    set_stage replay-prior-backup
    replay="$backup/replayed-prior-backup.mv.db"
    cp -- "$reported_baseline" "$replay"
    run_h2_migration "$reported_baseline" "$replay" ||
        fail "Migration replay against the retained backup failed. The live application was not stopped."
    verify_schema_contract "$replay" ||
        fail "The replay against the retained backup failed the candidate contract. The live application was not stopped."
    printf '[stage] replay-prior-backup: migration and candidate contract passed\n'
fi

take_live_snapshot
rehearsal="$backup/migrated-rehearsal.mv.db"
cp -- "$backup/database.mv.db" "$rehearsal"
migration_needed=false
if ! verify_schema_contract "$rehearsal" ready >"$backup/baseline-schema.log" 2>&1; then
    migration_needed=true
    set_stage migrate-isolated-rehearsal
    run_h2_migration "$backup/database.mv.db" "$rehearsal" ||
        fail "Migration rehearsal failed. Production schema was preserved."
fi
set_stage post-migration-candidate-contract
verify_schema_contract "$rehearsal" ready ||
    fail "The rehearsal is missing required candidate schema objects. Production schema was preserved."
verify_both_releases "$rehearsal"
[[ "$(fetch_tip)" == "$revision" ]] || fail "The production branch advanced during rehearsal."
database_is_closed && cmp -s -- "$H2_FILE" "$backup/database.mv.db" &&
    cmp -s -- "$LIVE_JAR" "$backup/application.jar" ||
    fail "The live database or JAR changed during rehearsal."
if [[ "$migration_needed" == true ]]; then
    set_stage apply-rehearsed-live-migration
    run_h2_migration "$backup/database.mv.db" "$H2_FILE" ||
        fail "Live migration failed. Retained the current H2 file and all verified backups."
    set_stage verify-live-candidate-contract
    verify_schema_contract "$H2_FILE" ready || fail "Live schema verification failed; the migration backups were retained."
    sync -f -- "$H2_FILE"
else
    printf '[stage] no live migration required\n'
fi
fi

if [[ "$transition_needed" == true ]]; then
    cmp -s -- "$launcher" "$backup/launcher.before" || fail "The launcher changed during rehearsal."
    launcher_changed=true
    replace_file "$backup/launcher.after" "$launcher" "$backup/launcher.before" ||
        fail "Could not atomically update the PM2 launcher."
    sync -f -- "${launcher%/*}"
fi

if [[ "$restart_required" == true ]]; then
    set_stage restart-validate-only-runtime
    pm2_command restart smartstock >/dev/null
    wait_until_healthy true || fail "The original release did not return to health."
fi
read_runtime_settings || fail "The restarted JVM did not retain the required runtime settings."
[[ "$(credential_fingerprint)" == "$original_credentials" ]] ||
    fail "The restarted JVM did not retain the original credentials."
set_stage authenticated-https-before-worker-install
verify_production_admin || fail "Production HTTPS administrator authentication failed."
restart_required=false
launcher_changed=false
unset db_user db_password admin_password original_credentials
[[ "$(fetch_tip)" == "$revision" ]] || fail "The production branch advanced during schema validation."
actual=$(sha256sum -- "$staged")
[[ "${actual%% *}" == "$worker_hash" ]] || fail "Staged worker changed during validation."
if [[ ! -e "$deployed_sha" ]]; then
    baseline_file=$(mktemp "$state/install-sha.XXXXXX")
    printf '%s\n' "$previous_sha" > "$baseline_file"
    sync -f -- "$baseline_file"
    mv -T -- "$baseline_file" "$deployed_sha"
    sync -f -- "$state"
fi
set_stage install-versioned-worker
chmod 700 -- "$staged"
sync -f -- "$staged"
mv -fT -- "$staged" "$worker"
sync -f -- "$dir"

# Release the lock before the installed dispatcher acquires it for preflight.
flock -u 9
env SSH_ORIGINAL_COMMAND='check automated-v1' /bin/bash "$worker" |
    grep -Fx 'SMARTSTOCK_AUTOMATED_PREFLIGHT_V1'
printf 'Installed verified worker. Private rehearsal backup: %s\n' "$backup"
REMOTE_INSTALLER
bash -n "$payload"
log=$(mktemp "$state/install-worker.XXXXXX")
printf 'DCISM installation log: %s\n' "$log"
env -u SSH_ORIGINAL_COMMAND nohup /bin/bash "$payload" "$revision" "$worker_hash" "$baseline" "$migration_hash" "$tool_hash" "$contract_hash" "$resume_mode" \
    </dev/null >"$log" 2>&1 &
process=$!
report_install_log() {
    grep -E '^\[(stage|failed)\]|^Failed stage:|^Missing filesystem input:|^Resolved filesystem input:|^Java working directory:|^  at |^Authentication probe:' "$log" || true
}
if wait "$process"; then
    report_install_log
    grep -Fx 'SMARTSTOCK_AUTOMATED_PREFLIGHT_V1' "$log"
else
    report_install_log >&2
    printf 'Installation stopped. Inspect the private log on DCISM.\n' >&2
    exit 1
fi
REMOTE_BODY
}

send_installer | ssh -T -p 22072 \
    -o StrictHostKeyChecking=yes -o BatchMode=no -o PubkeyAuthentication=no \
    -o PreferredAuthentications=keyboard-interactive,password \
    -o ServerAliveInterval=20 -o ServerAliveCountMax=3 \
    s23102230@ver.dcism.org '/bin/bash -s'

run_workflow() {
    local deploy=$1 id sha job
    assert_tip
    id=$(printf '{"ref":"%s","inputs":{"deploy":%s},"return_run_details":true}\n' "$branch" "$deploy" |
        gh api --method POST "repos/$repo/actions/workflows/deploy.yml/dispatches" --input - --jq .workflow_run_id)
    [[ "$id" =~ ^[0-9]+$ ]] || fail "GitHub did not return a workflow run ID."
    printf 'Monitoring https://github.com/%s/actions/runs/%s\n' "$repo" "$id"
    MSYS2_ARG_CONV_EXCL='*' timeout 55m gh run watch "$id" -R "$repo" --exit-status
    sha=$(gh run view "$id" -R "$repo" --json headSha --jq .headSha)
    [[ "$sha" == "$revision" ]] || fail "Workflow ran for a different commit."
    job=$(gh run view "$id" -R "$repo" --json jobs \
        --jq '.jobs[] | select(.name == "deploy" and .conclusion == "success") | .databaseId')
    [[ "$job" =~ ^[0-9]+$ ]] || fail "GitHub did not report a successful deployment job."
    if [[ "$deploy" == true ]]; then
        gh run view "$id" -R "$repo" --job "$job" --log |
            awk -v sha="$revision" 'index($0, "Server deployment and public health checks passed for " sha ".") && $0 !~ /echo/ { passed=1 } END { exit !passed }'
    fi
}

run_workflow false
run_workflow true
public=$(curl --fail --silent --show-error --proto '=https' --max-time 15 \
    --write-out $'\n%{http_code}' https://smartstock.dcism.org/login)
[[ "$public" == *SmartStock* && "$public" == *$'\n200' ]] || fail "Public SmartStock login did not return HTTP 200."
printf 'Deployment confirmed for %s and the public login endpoint is healthy.\n' "$revision"
