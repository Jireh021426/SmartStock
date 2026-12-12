#!/usr/bin/env bash
set -euo pipefail
worker="$(dirname -- "${BASH_SOURCE[0]}")/deploy-dcism.sh"
temp_root=$(realpath -e -- "${TMPDIR:-/tmp}")
scratch=$(mktemp -d "$temp_root/smartstock-recovery.XXXXXX")
cleanup() {
    local resolved
    resolved=$(realpath -e -- "$scratch") || return
    if [[ "$resolved" == "$scratch" && "${resolved%/*}" == "$temp_root" && "${resolved##*/}" == smartstock-recovery.* ]]; then
        rm -rf -- "$resolved"
    fi
}
trap cleanup EXIT

# Use the production recovery function with controlled process and filesystem fixtures.
eval "$(sed -n '/^replace_file() {/,/^}/p; /^recover() {/,/^}/p' "$worker")"
state="$scratch/state"
pending="$state/pending"
deployed_sha="$state/deployed-sha"
LIVE_JAR="$scratch/application.jar"
H2_FILE="$scratch/production.mv.db"
journal="$state/backup.fixture"
sha=26a70414256114c9157c2bb21cd73190c8884afa
sync() { :; }
healthy() { [[ "$running" == yes ]]; }
stop_application() { running=no; }
read_runtime_settings() { [[ "$valid_settings" == yes ]]; }
wait_until_healthy() { healthy; }
pm2_command() {
    [[ "$1 $2" == "restart smartstock" ]]
    restarts=$((restarts + 1))
    running="$restart_result"
}
fixture() {
    mkdir -p -- "$journal"
    printf '%s\n' 'previous application' >"$journal/application.jar"
    printf '%s\n' 'original retained archive' >"$journal/database.mv.db"
    printf '%s\n' 'newer live transactions' >"$H2_FILE"
    cp -- "$journal/application.jar" "$LIVE_JAR"
    printf '%s\0' "$LIVE_JAR" "$H2_FILE" >"$journal/paths"
    : >"$journal/automated-v1"
    printf '%s\n' "$sha" >"$journal/previous-sha"
    (cd "$journal" && sha256sum application.jar database.mv.db >checksums)
    printf '%s\n' "$journal" >"$pending"
    rm -f -- "$journal/restore-required"
    running=yes
    valid_settings=yes
    restart_result=yes
    restarts=0
}
verify_recovered() {
    [[ ! -e "$pending" && ! -e "$journal/restore-required" ]]
    [[ "$(<"$deployed_sha")" == "$sha" && "$(<"$H2_FILE")" == 'newer live transactions' ]]
    cmp -s -- "$LIVE_JAR" "$journal/application.jar"
}

fixture
recover
verify_recovered
[[ "$restarts" == 0 ]]

fixture
printf '%s\n' 'unexpected live jar' >"$LIVE_JAR"
if recover; then exit 1; fi
[[ -f "$pending" && "$restarts" == 0 ]]

fixture
running=no
recover
verify_recovered
[[ "$restarts" == 1 ]]

fixture
: >"$journal/restore-required"
printf '%s\n' 'candidate application' >"$LIVE_JAR"
restart_result=no
if recover; then exit 1; fi
[[ -f "$pending" && -f "$journal/restore-required" ]]
[[ "$(<"$H2_FILE")" == 'newer live transactions' ]]
restart_result=yes
recover
verify_recovered

fixture
: >"$journal/restore-required"
printf '%s\n' 'corrupt backup' >"$journal/database.mv.db"
if recover; then exit 1; fi
[[ -f "$pending" && -f "$journal/restore-required" && "$restarts" == 0 && "$running" == yes ]]

fixture
valid_settings=no
if recover; then exit 1; fi
[[ -f "$pending" && "$restarts" == 0 ]]

fixture
mkdir -- "$state/journal-directory"
pending="$state/journal-directory"
if recover; then exit 1; fi
[[ -d "$pending" && "$restarts" == 0 ]]

printf 'Seven deployment journal recovery scenarios passed.\n'
