#!/bin/bash
set -euo pipefail
umask 077

runtime="$HOME/smartstock-runtime"
state="$runtime/.deployment"
project="$HOME/smartstock.dcism.org"
branch=frontend-professor-demo
health_url=http://127.0.0.1:20363/login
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
    if [[ "$SSH_ORIGINAL_COMMAND" == check ]]; then
        log=$(mktemp "$state/check.XXXXXX")
        env -u SSH_ORIGINAL_COMMAND /bin/bash "$0" --check >"$log" 2>&1
        exit
    fi
    [[ "$SSH_ORIGINAL_COMMAND" =~ ^deploy\ ([0-9a-f]{40})$ ]] || fail "Expected deploy and a commit SHA."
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
for command in pm2 git curl timeout nohup; do
    command -v "$command" >/dev/null || fail "Missing command: $command"
done

pm2_command() {
    # The daemon and its children must never inherit the deployment lock.
    timeout 45s pm2 "$@" 9>&-
}

database_open_by() {
    local fd target
    for fd in "$1"/fd/*; do
        target=$(readlink -- "$fd") || continue
        [[ "$target" == "$H2_FILE" || "$target" == "$H2_FILE (deleted)" ]] && return 0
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

managed_application_is_running() {
    local pid cwd argument jar_path
    pid=$(pm2_command pid smartstock) || return 1
    [[ "$pid" =~ ^[1-9][0-9]*$ ]] || return 1
    database_open_by "/proc/$pid" 2>/dev/null || return 1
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

healthy() {
    local status
    status=$(curl --silent --noproxy '*' --max-time 3 --output /dev/null \
        --write-out '%{http_code}' "$health_url") || return 1
    [[ "$status" == 200 ]] && managed_application_is_running
}

wait_until_healthy() {
    local deadline=$((SECONDS + 120))
    while ((SECONDS < deadline)); do
        healthy && return 0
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
    local backup
    [[ -f "$pending" ]] || return 0
    read -r backup <"$pending" || return 1
    [[ "$backup" == "$state"/backup.* && -d "$backup" ]] || return 1
    if ! cmp -s -- "$backup/paths" <(printf '%s\0' "$LIVE_JAR" "$H2_FILE"); then
        printf 'Deployment paths changed since the backup. Restore the recorded configuration before recovery.\n' >&2
        return 1
    fi
    printf 'Recovering previous release from %s\n' "$backup"
    # This marker is written only after both backups finish and before any replacement.
    if [[ -f "$backup/restore-required" ]]; then
        [[ -s "$backup/application.jar" && -s "$backup/database.mv.db" ]] || return 1
        stop_application || return 1
        if [[ -f "$backup/candidate-started" && -f "$H2_FILE" &&
              ! -e "$backup/candidate-database.mv.db" ]]; then
            cp -- "$H2_FILE" "$backup/candidate-database.tmp" || return 1
            cmp -s -- "$H2_FILE" "$backup/candidate-database.tmp" || return 1
            mv -T -- "$backup/candidate-database.tmp" "$backup/candidate-database.mv.db" || return 1
            sync -f -- "$state" || return 1
        fi
        replace_file "$backup/database.mv.db" "$H2_FILE" "$backup/database.mv.db" || return 1
        replace_file "$backup/application.jar" "$LIVE_JAR" "$backup/application.jar" || return 1
        sync -f -- "${H2_FILE%/*}" "${LIVE_JAR%/*}" || return 1
        rm -- "$backup/restore-required" || return 1
        sync -f -- "$state" || return 1
    fi
    pm2_command restart smartstock >/dev/null || return 1
    wait_until_healthy || return 1
    rm -- "$pending" || return 1
    sync -f -- "$state" || return 1
    printf 'Previous release passed its health check.\n'
}

if [[ "$1" == --recover ]]; then
    recover || fail "Recovery failed. Keep the deployment journal and inspect PM2 locally."
    exit
fi

if [[ "$1" == --check ]]; then
    [[ ! -e "$pending" ]] || fail "An unfinished deployment requires recovery."
    java_version=$("$JAVA_HOME/bin/java" -version 2>&1) || fail "Java is unavailable under JAVA_HOME."
    [[ "$java_version" =~ version\ \"21[.\"] ]] || fail "Expected Java 21."
    git -C "$project" rev-parse --git-dir >/dev/null
    timeout 30s git -C "$project" ls-remote --exit-code "$repository" "refs/heads/$branch"
    healthy || fail "Expected HTTP 200 and the configured JAR and H2 file in the PM2 SmartStock JVM."
    printf 'SmartStock deployment preflight passed.\n'
    exit
fi

sha=$2
recover || fail "An unfinished deployment could not be recovered."
healthy || fail "The current release or its configured H2 file failed preflight."

fetch_branch() {
    timeout 120s git -C "$project" fetch --no-tags --no-recurse-submodules "$repository" "refs/heads/$branch" || return 1
    git -C "$project" rev-parse --verify 'FETCH_HEAD^{commit}'
}

tip=$(fetch_branch)
if [[ "$tip" != "$sha" ]]; then
    printf 'Skipped commit %s because it is no longer the deployment branch tip.\n' "$sha"
    exit 3
fi

build=$(mktemp -d "$state/build.XXXXXX")
rollback_on_exit() {
    local status=$?
    trap - EXIT
    trap '' INT TERM
    if [[ -f "$pending" ]]; then
        status=1
        recover || printf 'Rollback failed. The deployment journal and backups were retained.\n' >&2
    fi
    if [[ -d "$build/source" ]]; then
        git -C "$project" worktree remove --force "$build/source" || status=1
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
printf '%s\0' "$LIVE_JAR" "$H2_FILE" > "$backup/paths"
printf '%s\n' "$backup" > "$backup/pending"
mv -T -- "$backup/pending" "$pending"
sync -f -- "$state"
stop_application || fail "PM2 did not stop or H2 remained open."
cp -p -- "$H2_FILE" "$backup/database.mv.db"
cmp -s -- "$H2_FILE" "$backup/database.mv.db" || fail "H2 backup verification failed."
touch -- "$backup/restore-required"
sync -f -- "$state"
replace_file "$candidate" "$LIVE_JAR" "$LIVE_JAR"
sync -f -- "${LIVE_JAR%/*}"
touch -- "$backup/candidate-started"
sync -f -- "$state"
pm2_command restart smartstock >/dev/null
wait_until_healthy || fail "Updated release failed its login or database health check."
rm -- "$pending"
sync -f -- "$state"
printf 'Deployed %s. Previous JAR and H2 database: %s\n' "$sha" "$backup"
