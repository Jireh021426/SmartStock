#!/bin/bash
set -euo pipefail
umask 077

runtime="$HOME/smartstock-runtime"
state="$runtime/.deployment"
project="$HOME/smartstock.dcism.org"
branch=frontend-professor-demo
health_url=http://127.0.0.1:20363/login
public_health_url=https://smartstock.dcism.org/login
deployed_sha="$state/deployed-sha"
pending="$state/pending"

fail() {
    printf '%s\n' "$*" >&2
    exit 1
}

[[ -d "$runtime" ]] || fail "Missing SmartStock runtime directory."
mkdir -p -m 700 -- "$state"
[[ -O "$state" && ! -L "$state" ]] || fail "The deployment directory must be owned by the SSH account."
chmod 700 -- "$state"

# The SSH key is restricted to this dispatcher. The worker survives SSH disconnects.
if [[ -v SSH_ORIGINAL_COMMAND ]]; then
    if [[ "$SSH_ORIGINAL_COMMAND" == 'check automated-v1' ]]; then
        log=$(mktemp "$state/check.XXXXXX")
        env -u SSH_ORIGINAL_COMMAND /bin/bash "$0" --check >"$log" 2>&1
        printf 'SMARTSTOCK_AUTOMATED_PREFLIGHT_V1\n'
        exit
    fi
    [[ "$SSH_ORIGINAL_COMMAND" =~ ^deploy\ automated-v1\ ([0-9a-f]{40})$ ]] ||
        fail "Expected the versioned SmartStock deployment protocol."
    sha=${BASH_REMATCH[1]}
    log=$(mktemp "$state/deploy-$sha.XXXXXX")
    env -u SSH_ORIGINAL_COMMAND nohup /bin/bash "$0" --deploy "$sha" </dev/null >"$log" 2>&1 &
    if wait "$!"; then
        printf 'Deployment request completed. Server log: %s\n' "${log##*/}"
    else
        status=$?
        if [[ "$status" == 3 ]] && grep -q '^Skipped commit ' "$log"; then
            exit 3
        fi
        printf 'Deployment failed. Inspect the private server log: %s\n' "${log##*/}" >&2
        exit 1
    fi
    exit
fi

case "${1:-}" in
    --check|--recover) [[ $# == 1 ]] || fail "Unexpected arguments." ;;
    --deploy) [[ $# == 2 && "$2" =~ ^[0-9a-f]{40}$ ]] || fail "Invalid commit SHA." ;;
    *) fail "Expected --check, --recover, or --deploy with a SHA." ;;
esac

exec 9>"$state/lock"
flock -n 9 || fail "Another SmartStock deployment or recovery holds the lock."

# Owner-only configuration with paths, separate from the application's environment.
config="$state/paths.sh"
[[ -f "$config" && -O "$config" && ! -L "$config" &&
   "$(stat -c '%a' -- "$config")" == 600 ]] || fail "Expected an account-owned paths.sh with mode 600."
source "$config"
: "${LIVE_JAR:?Set LIVE_JAR in paths.sh}"
: "${H2_FILE:?Set H2_FILE in paths.sh}"
export JAVA_HOME="$HOME/tools/java21"
export PATH="$JAVA_HOME/bin:$PATH"
export GIT_TERMINAL_PROMPT=0
repository=https://github.com/Jireh021426/SmartStock.git

for path in "$LIVE_JAR" "$H2_FILE"; do
    [[ "$path" == /* && ! -L "$path" && "$path" == "$(realpath -m -- "$path")" ]] ||
        fail "Configure canonical paths to the JAR and H2 file."
    [[ ! -e "$path" || ( -f "$path" && -O "$path" ) ]] ||
        fail "Existing application files must be account-owned regular files."
    [[ -f "$pending" || -s "$path" ]] || fail "The JAR and H2 file must be present and nonempty."
    [[ -w "${path%/*}" ]] || fail "The application file directory must be writable."
done
[[ "$LIVE_JAR" == *.jar && "$H2_FILE" == *.mv.db ]] || fail "Expected a JAR and an H2 MVStore file."
[[ -d /proc/self/fd ]] || fail "Linux /proc file descriptor access is required."
for command in pm2 git curl timeout nohup flock jar; do
    command -v "$command" >/dev/null || fail "Missing command: $command"
done

pm2_command() {
    # The daemon and its children must never inherit the deployment lock.
    timeout 45s pm2 "$@" 9>&-
}

database_open_by() {
    local fd target accept_deleted=${2:-true}
    for fd in "$1"/fd/*; do
        target=$(readlink -- "$fd") || continue
        [[ "$target" == "$H2_FILE" ]] && return 0
        [[ "$accept_deleted" == true && "$target" == "$H2_FILE (deleted)" ]] && return 0
    done
    return 1
}

database_is_closed() {
    local proc base="${H2_FILE%.mv.db}"
    for proc in /proc/[0-9]*; do
        [[ -O "$proc" ]] || continue
        database_open_by "$proc" 2>/dev/null && return 1
    done
    [[ ! -e "$base.lock.db" && ! -e "$base.newFile" && ! -e "$base.tempFile" &&
        ! -e "$H2_FILE.newFile" && ! -e "$H2_FILE.tempFile" ]]
}

# Resolve the Java process from the PM2-owned process tree. A launcher may
# retain its process instead of exec'ing Java. Match both the JAR and open H2.
application_process_matches() {
    local pid=$1 cwd argument jar_path
    database_open_by "/proc/$pid" false 2>/dev/null || return 1
    cwd=$(readlink -- "/proc/$pid/cwd") || return 1
    while IFS= read -r -d '' argument; do
        [[ "$argument" == -jar ]] || continue
        IFS= read -r -d '' jar_path || return 1
        [[ "$jar_path" == /* ]] || jar_path="$cwd/$jar_path"
        [[ "$(realpath -e -- "$jar_path")" == "$LIVE_JAR" ]]
        return
    done <"/proc/$pid/cmdline"
    return 1
}

managed_application_pid() {
    local root pid child children match=
    root=$(pm2_command pid smartstock) || return 1
    [[ "$root" =~ ^[1-9][0-9]*$ ]] || return 1
    local -a queue=("$root")
    while (("${#queue[@]}" > 0)); do
        pid=${queue[0]}
        queue=("${queue[@]:1}")
        [[ -O "/proc/$pid" ]] || continue
        if application_process_matches "$pid" 2>/dev/null; then
            [[ -z "$match" ]] || return 1
            match=$pid
        fi
        children=
        if IFS= read -r children 2>/dev/null <"/proc/$pid/task/$pid/children" || [[ -n "$children" ]]; then
            for child in $children; do
                [[ "$child" =~ ^[1-9][0-9]*$ ]] && queue+=("$child")
            done
        fi
    done
    [[ -n "$match" ]] && printf '%s\n' "$match"
}

healthy() {
    local status
    status=$(curl --silent --noproxy '*' --max-time 3 --output /dev/null \
        --write-out '%{http_code}' "$health_url") || return 1
    [[ "$status" == 200 ]] && managed_application_pid >/dev/null
}

public_healthy() {
    local response
    response=$(curl --silent --fail --noproxy '*' --proto '=https' --max-time 5 \
        --write-out $'\n%{http_code}' "$public_health_url") || return 1
    [[ "$response" == *$'\n200' && "$response" == *SmartStock* ]]
}

# Read the existing PM2 JVM's environment without putting credentials on the command line.
read_runtime_settings() {
    local pid setting argument
    pid=$(managed_application_pid) || return 1
    db_user= db_password= admin_password= ddl= migration= sql_init=
    local fallback_user= fallback_password=
    while IFS= read -r -d '' setting; do
        case "$setting" in
            SMARTSTOCK_DB_USER=*) fallback_user=${setting#*=} ;;
            SMARTSTOCK_DB_PASSWORD=*) fallback_password=${setting#*=} ;;
            SPRING_DATASOURCE_USERNAME=*) db_user=${setting#*=} ;;
            SPRING_DATASOURCE_PASSWORD=*) db_password=${setting#*=} ;;
            SMARTSTOCK_ADMIN_PASSWORD=*) admin_password=${setting#*=} ;;
            SPRING_JPA_HIBERNATE_DDL_AUTO=*) ddl=${setting#*=} ;;
            SMARTSTOCK_MIGRATION_ENABLED=*) migration=${setting#*=} ;;
            SPRING_SQL_INIT_MODE=*) sql_init=${setting#*=} ;;
            SPRING_APPLICATION_JSON=?*|SPRING_JPA_PROPERTIES_*=*|SPRING_FLYWAY_ENABLED=true|SPRING_LIQUIBASE_ENABLED=true|\
            JAVA_TOOL_OPTIONS=?*|JDK_JAVA_OPTIONS=?*|_JAVA_OPTIONS=?*)
                return 1 ;;
        esac
    done <"/proc/$pid/environ"
    while IFS= read -r -d '' argument; do
        case "$argument" in
            --spring.*|--smartstock.*|-Dspring.*|-Dsmartstock.*) return 1 ;;
        esac
    done <"/proc/$pid/cmdline"
    db_user=${db_user:-$fallback_user}
    db_password=${db_password:-$fallback_password}
    [[ "$ddl" == validate && "$migration" == false && "$sql_init" == never &&
        -n "$db_user" && -n "$db_password" && -n "$admin_password" ]]
}

verify_schema() {
    local probe="$build/schema-probe" log process deadline
    mkdir -m 700 -- "$probe" || return 1
    cp -- "$backup/database.mv.db" "$probe/database.mv.db" || return 1
    cmp -s -- "$backup/database.mv.db" "$probe/database.mv.db" || return 1
    log="$backup/schema-probe.log"
    (
        cd "$probe" || exit 1
        local exported
        for exported in $(compgen -e); do
            case "$exported" in PATH|HOME|LANG|JAVA_HOME) ;; *) unset "$exported" 2>/dev/null || true ;; esac
        done
        export SMARTSTOCK_ADMIN_PASSWORD="$admin_password"
        export SPRING_DATASOURCE_USERNAME="$db_user" SPRING_DATASOURCE_PASSWORD="$db_password"
        exec timeout --kill-after=5s 95s "$JAVA_HOME/bin/java" -jar "$candidate" \
            "--spring.datasource.url=jdbc:h2:file:$probe/database;IFEXISTS=TRUE;ACCESS_MODE_DATA=r" \
            --spring.config.location=classpath:/application.properties \
            --spring.jpa.hibernate.ddl-auto=validate --spring.sql.init.mode=never \
            --smartstock.migration.enabled=false --server.address=127.0.0.1 --server.port=0
    ) >"$log" 2>&1 9>&- &
    process=$!
    deadline=$((SECONDS + 80))
    local verified=false
    while kill -0 "$process" 2>/dev/null && ((SECONDS < deadline)); do
        if grep -Fq 'Started SmartStockApplication' "$log"; then
            verified=true
            break
        fi
        sleep 1
    done
    kill -TERM "$process" 2>/dev/null || true
    wait "$process" || true
    [[ "$verified" == true ]] && cmp -s -- "$backup/database.mv.db" "$probe/database.mv.db"
}

wait_until_healthy() {
    local require_public=$1 deadline=$((SECONDS + 120)) consecutive=0
    while ((SECONDS < deadline)); do
        if healthy && { [[ "$require_public" == false ]] || public_healthy; }; then
            consecutive=$((consecutive + 1))
            ((consecutive >= 2)) && return 0
        else
            consecutive=0
        fi
        sleep 3
    done
    return 1
}

stop_application() {
    local deadline pid
    pm2_command stop smartstock >/dev/null || return 1
    deadline=$((SECONDS + 20))
    while ((SECONDS < deadline)); do
        pid=$(pm2_command pid smartstock) || return 1
        if [[ "$pid" == 0 || -z "$pid" ]] && database_is_closed; then
            return 0
        fi
        sleep 1
    done
    return 1
}

replace_file() {
    local source=$1 destination=$2 mode_reference=$3 staged
    staged=$(mktemp "${destination}.deploy.XXXXXX") || return 1
    if cp -- "$source" "$staged" && chmod --reference="$mode_reference" -- "$staged" &&
        mv -fT -- "$staged" "$destination"; then
        return 0
    fi
    rm -f -- "$staged"
    return 1
}

recover() {
    local backup restored_sha canonical canonical_state
    [[ -e "$pending" || -L "$pending" ]] || return 0
    [[ -f "$pending" && ! -L "$pending" && -O "$pending" ]] || return 1
    read -r backup <"$pending" || return 1
    [[ "$backup" == "$state"/backup.* && -d "$backup" && ! -L "$backup" && -O "$backup" ]] || return 1
    canonical=$(realpath -e -- "$backup") || return 1
    canonical_state=$(realpath -e -- "$state") || return 1
    [[ "${canonical%/*}" == "$canonical_state" && "${backup%/*}" == "$state" ]] || return 1
    if ! cmp -s -- "$backup/paths" <(printf '%s\0' "$LIVE_JAR" "$H2_FILE"); then
        printf 'Deployment paths changed since the backup. Restore the recorded configuration before recovery.\n'
        return 1
    fi
    printf 'Recovering previous release from %s\n' "$backup"
    # Older journal formats may replace the database. Leave them to their own recovery procedure.
    [[ -f "$backup/automated-v1" && -s "$backup/application.jar" && ! -L "$backup/application.jar" ]] || return 1
    read -r restored_sha <"$backup/previous-sha" || return 1
    [[ "$restored_sha" =~ ^[0-9a-f]{40}$ ]] || return 1
    if [[ -f "$backup/checksums" ]]; then
        (cd "$backup" && grep -E '^[0-9a-f]{64} [ *]application\.jar$' checksums | sha256sum --status -c -) ||
            { printf 'Recovery JAR checksum failed.\n' >&2; return 1; }
    elif [[ -f "$backup/application.sha256" ]]; then
        (cd "$backup" && sha256sum --status -c application.sha256) ||
            { printf 'Recovery JAR checksum failed.\n' >&2; return 1; }
    fi

    if [[ -e "$backup/restore-required" || -L "$backup/restore-required" ]]; then
        [[ -f "$backup/restore-required" && ! -L "$backup/restore-required" ]] || return 1
        [[ -s "$backup/database.mv.db" && -f "$backup/checksums" ]] || return 1
        (cd "$backup" && grep -E '^[0-9a-f]{64} [ *]database\.mv\.db$' checksums | sha256sum --status -c -) ||
            { printf 'Retained H2 backup checksum failed.\n' >&2; return 1; }
        stop_application || { printf 'PM2 or H2 did not stop during JAR recovery.\n' >&2; return 1; }
        replace_file "$backup/application.jar" "$LIVE_JAR" "$backup/application.jar" || return 1
        sync -f -- "${LIVE_JAR%/*}" || return 1
        # Keep the marker until the restored release is healthy and its SHA is recorded.
        pm2_command restart smartstock >/dev/null || return 1
    else
        cmp -s -- "$backup/application.jar" "$LIVE_JAR" ||
            { printf 'Pre-cutover recovery found a different live JAR. Leave the journal in place.\n' >&2; return 1; }
        if healthy; then
            printf 'Previous JAR is already serving with the configured live H2 file. Restart skipped.\n'
        else
            pm2_command restart smartstock >/dev/null || return 1
        fi
    fi
    wait_until_healthy false || { printf 'Recovery could not verify the PM2-owned JVM, live H2 file, and local login.\n' >&2; return 1; }
    read_runtime_settings || { printf 'Recovered JVM is not using the expected validate-only settings.\n' >&2; return 1; }
    unset db_user db_password admin_password
    replace_file "$backup/previous-sha" "$deployed_sha" "$backup/previous-sha" || return 1
    if [[ -f "$backup/restore-required" ]]; then
        rm -- "$backup/restore-required" || return 1
        sync -f -- "$backup" || return 1
    fi
    rm -- "$pending" || return 1
    sync -f -- "$state" || return 1
    printf 'Previous release passed its health check.\n'
}

if [[ "$1" == --recover ]]; then
    recover || fail "Recovery failed. Keep the deployment journal and inspect PM2 locally."
    exit
fi

read_deployed_sha() {
    [[ -f "$deployed_sha" && ! -L "$deployed_sha" && -O "$deployed_sha" ]] ||
        fail "Record the verified currently deployed commit before enabling automated deployment."
    read -r previous_sha <"$deployed_sha"
    [[ "$previous_sha" =~ ^[0-9a-f]{40}$ ]] || fail "Invalid deployed commit record."
}

if [[ "$1" == --check ]]; then
    [[ ! -e "$pending" && ! -L "$pending" ]] || fail "An unfinished deployment requires recovery."
    read_deployed_sha
    java_version=$("$JAVA_HOME/bin/java" -version 2>&1) || fail "Java is unavailable under JAVA_HOME."
    [[ "$java_version" =~ version\ \"21[.\"] ]] || fail "Expected Java 21."
    git -C "$project" rev-parse --git-dir >/dev/null
    timeout 30s git -C "$project" ls-remote --exit-code "$repository" "refs/heads/$branch"
    healthy && public_healthy || fail "The existing SmartStock release failed a local or public health check."
    read_runtime_settings || fail "PM2 JVM must use validate-only schema settings and the expected environment-based credentials."
    printf 'SmartStock deployment preflight passed.\n'
    exit
fi

sha=$2
recover || fail "An unfinished deployment could not be recovered."
read_deployed_sha
healthy && public_healthy || fail "The current release failed health preflight."
read_runtime_settings || fail "PM2 JVM does not meet the validate-only deployment requirements."

fetch_branch() {
    timeout 120s git -C "$project" fetch --no-tags --no-recurse-submodules "$repository" "refs/heads/$branch" || return 1
    git -C "$project" rev-parse --verify 'FETCH_HEAD^{commit}'
}

tip=$(fetch_branch)
if [[ "$tip" != "$sha" ]]; then
    printf 'Skipped commit %s because it is no longer the deployment branch tip.\n' "$sha"
    exit 3
fi

git -C "$project" merge-base --is-ancestor "$previous_sha" "$sha" ||
    fail "The tested commit does not descend from the deployed commit."

build=$(mktemp -d "$state/build.XXXXXX")
rollback_on_exit() {
    local status=$?
    trap - EXIT
    trap '' INT TERM
    if [[ -f "$pending" ]]; then
        if ! recover; then
            status=1
            printf 'Rollback failed. The deployment journal and backups were retained.\n' >&2
        elif ((status == 0)); then
            status=1
        fi
    fi
    if [[ -d "$build/source" ]]; then
        git -C "$project" worktree remove --force "$build/source" || status=1
    fi
    if [[ -d "$build/schema-probe" ]]; then
        rm -rf -- "$build/schema-probe" || status=1
    fi
    rmdir -- "$build" || status=1
    exit "$status"
}
trap rollback_on_exit EXIT
trap 'exit 1' INT TERM

git -C "$project" worktree add --detach "$build/source" "$sha"
[[ "$(git -C "$build/source" rev-parse HEAD)" == "$sha" ]] || fail "Unexpected build commit."
(
    cd "$build/source"
    timeout 25m bash mvnw --batch-mode --no-transfer-progress -DskipTests clean package
)
candidate="$build/source/target/smartstock-0.0.1-SNAPSHOT.jar"
[[ -s "$candidate" ]] || fail "The Maven build did not produce the expected JAR."
jar tf "$candidate" | awk '/^BOOT-INF\/classes\// { found=1 } END { exit !found }'
tip=$(fetch_branch)
if [[ "$tip" != "$sha" ]]; then
    printf 'Skipped commit %s because the deployment branch advanced during the build.\n' "$sha"
    exit 3
fi

backup=$(mktemp -d "$state/backup.XXXXXX")
cp -p -- "$LIVE_JAR" "$backup/application.jar"
cmp -s -- "$LIVE_JAR" "$backup/application.jar" || fail "JAR backup verification failed."
(cd "$backup" && sha256sum application.jar >application.sha256 && sha256sum --status -c application.sha256)
printf '%s\0' "$LIVE_JAR" "$H2_FILE" > "$backup/paths"
touch -- "$backup/automated-v1"
printf '%s\n' "$previous_sha" > "$backup/previous-sha"
printf '%s\n' "$backup" > "$backup/pending"
sync -f -- "$backup"
mv -T -- "$backup/pending" "$pending"
sync -f -- "$state"
stop_application || fail "PM2 did not stop or H2 remained open."
cp -p -- "$H2_FILE" "$backup/database.mv.db"
cmp -s -- "$H2_FILE" "$backup/database.mv.db" || fail "H2 backup verification failed."
(cd "$backup" && sha256sum application.jar database.mv.db > checksums && sha256sum --status -c checksums)
if ! verify_schema; then
    grep -Eo 'Schema-validation: (missing (table|column) \[[[:alnum:]_.$]+\]( in table \[[[:alnum:]_.$]+\])?|wrong column type encountered in column \[[[:alnum:]_.$]+\] in table \[[[:alnum:]_.$]+\])' \
        "$backup/schema-probe.log" 2>/dev/null | sort -u >&2 || true
    fail "The candidate did not validate against a read-only copy of production H2. Inspect the retained schema-probe.log."
fi
database_is_closed && cmp -s -- "$H2_FILE" "$backup/database.mv.db" ||
    fail "The live H2 file changed or was opened during schema validation."
unset db_user db_password admin_password
tip=$(fetch_branch)
if [[ "$tip" != "$sha" ]]; then
    printf 'Skipped commit %s because the branch advanced during schema validation.\n' "$sha"
    exit 3
fi
touch -- "$backup/restore-required"
sync -f -- "$backup"
replace_file "$candidate" "$LIVE_JAR" "$LIVE_JAR"
sync -f -- "${LIVE_JAR%/*}"
pm2_command restart smartstock >/dev/null
wait_until_healthy true || fail "Updated release failed its local or public health check."
read_runtime_settings || fail "The restarted JVM is missing the validate-only runtime settings."
unset db_user db_password admin_password
printf '%s\n' "$sha" > "$backup/deployed-sha"
mv -T -- "$backup/deployed-sha" "$deployed_sha"
rm -- "$pending"
sync -f -- "$state"
printf 'Deployed %s. Previous JAR and H2 database: %s\n' "$sha" "$backup"
