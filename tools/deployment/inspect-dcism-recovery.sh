#!/usr/bin/env bash
set -euo pipefail

state="$HOME/smartstock-runtime/.deployment"
config="$state/paths.sh"
[[ -f "$config" && ! -L "$config" && -O "$config" && "$(stat -c '%a' -- "$config")" == 600 ]]
source "$config"

printf 'Recorded deployed SHA: '
if read -r recorded <"$state/deployed-sha" && [[ "$recorded" =~ ^[0-9a-f]{40}$ ]]; then
    printf '%s\n' "$recorded"
else
    printf 'unavailable\n'
fi

root=$(timeout 20s pm2 pid smartstock)
printf 'PM2 root PID: %s\n' "${root//[!0-9]/}"
if [[ "$root" =~ ^[1-9][0-9]*$ ]]; then
    queue=("$root")
    while (("${#queue[@]}" > 0)); do
        pid=${queue[0]}
        queue=("${queue[@]:1}")
        [[ -O "/proc/$pid" ]] || continue
        cwd=$(readlink -- "/proc/$pid/cwd") || continue
        while IFS= read -r -d '' argument; do
            [[ "$argument" == -jar ]] || continue
            IFS= read -r -d '' jar_path || break
            [[ "$jar_path" == /* ]] || jar_path="$cwd/$jar_path"
            active_jar=$(realpath -e -- "$jar_path") || break
            if [[ "$active_jar" == "$LIVE_JAR" ]]; then
                printf 'PM2 descendant using configured JAR: %s\n' "$pid"
                sha256sum -- "$active_jar"
                for fd in "/proc/$pid"/fd/*; do
                    target=$(readlink -- "$fd") || continue
                    case "$target" in
                        "$H2_FILE"|"$H2_FILE (deleted)") printf 'Open H2: %s\n' "$target" ;;
                        "$LIVE_JAR"|"$LIVE_JAR (deleted)") sha256sum -- "$fd" || true ;;
                    esac
                done
            fi
            break
        done <"/proc/$pid/cmdline"
        children=
        if IFS= read -r children 2>/dev/null <"/proc/$pid/task/$pid/children" || [[ -n "$children" ]]; then
            for child in $children; do
                [[ "$child" =~ ^[1-9][0-9]*$ ]] && queue+=("$child")
            done
        fi
    done
fi
curl --silent --noproxy '*' --max-time 5 --output /dev/null --write-out 'Loopback login HTTP %{http_code}\n'     http://127.0.0.1:20363/login || true

if [[ ! -e "$state/pending" && ! -L "$state/pending" ]]; then
    printf 'No pending journal.\n'
    exit 0
fi
[[ -f "$state/pending" && ! -L "$state/pending" && -O "$state/pending" ]] ||
    { printf 'Pending journal is not a regular account-owned file.\n' >&2; exit 1; }
read -r backup <"$state/pending"
[[ "$backup" == "$state"/backup.* && "${backup%/*}" == "$state" && ! -L "$backup" && -O "$backup" ]]
canonical_backup=$(realpath -e -- "$backup")
[[ "${canonical_backup%/*}" == "$(realpath -e -- "$state")" ]]
printf 'Pending backup: %s\n' "$backup"
if cmp -s -- "$backup/paths" <(printf '%s\0' "$LIVE_JAR" "$H2_FILE"); then
    printf 'Recorded JAR and H2 paths match current configuration.\n'
else
    printf 'Recorded JAR and H2 paths differ from current configuration.\n'
fi
for marker in automated-v1 restore-required; do
    if [[ -f "$backup/$marker" ]]; then printf 'Marker present: %s\n' "$marker"; fi
done
if [[ -f "$backup/previous-sha" ]] && read -r prior <"$backup/previous-sha" && [[ "$prior" =~ ^[0-9a-f]{40}$ ]]; then
    printf 'Journal previous SHA: %s\n' "$prior"
fi
if [[ -f "$backup/checksums" ]]; then
    (
        cd "$backup"
        for artifact in application.jar database.mv.db; do
            if grep -E "^[0-9a-f]{64} [ *]${artifact//./\\.}$" checksums | sha256sum --status -c -; then
                printf 'Retained checksum verified: %s\n' "$artifact"
            else
                printf 'Retained checksum missing or invalid: %s\n' "$artifact"
            fi
        done
    )
fi
if cmp -s -- "$LIVE_JAR" "$backup/application.jar"; then
    printf 'Current configured JAR matches retained previous JAR.\n'
else
    printf 'Current configured JAR differs from retained previous JAR.\n'
fi
if [[ -f "$backup/schema-probe.log" ]]; then
    grep -Eo 'Schema-validation: (missing (table|column) \[[[:alnum:]_.$]+\]( in table \[[[:alnum:]_.$]+\])?|wrong column type encountered in column \[[[:alnum:]_.$]+\] in table \[[[:alnum:]_.$]+\])'         "$backup/schema-probe.log" | sort -u || true
fi
