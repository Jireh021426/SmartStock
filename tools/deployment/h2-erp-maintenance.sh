#!/usr/bin/env bash
set -euo pipefail
umask 077

script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
: "${SMARTSTOCK_H2_JAR:?Set SMARTSTOCK_H2_JAR to the H2 2.2.224 JAR}"
java_bin=${JAVA_HOME:+$JAVA_HOME/bin/}java

maintenance() {
    "$java_bin" --class-path "$SMARTSTOCK_H2_JAR" "$script_dir/H2ErpMaintenance.java" "$@"
}

case "${1:-}" in
    backup)
        : "${SMARTSTOCK_BACKUP_DIR:?Set SMARTSTOCK_BACKUP_DIR to an owner-only backup directory}"
        retention=${SMARTSTOCK_BACKUP_RETENTION_DAYS:-30}
        [[ $retention =~ ^[1-9][0-9]{0,3}$ ]] || { printf 'Invalid backup retention.\n' >&2; exit 1; }
        mkdir -p -m 700 -- "$SMARTSTOCK_BACKUP_DIR"
        directory=$(cd -- "$SMARTSTOCK_BACKUP_DIR" && pwd -P)
        [[ $(stat -c '%a:%u' -- "$directory") == "700:$(id -u)" ]] ||
            { printf 'Backup directory must be owner-only (0700).\n' >&2; exit 1; }
        exec 9>"$directory/.backup.lock"
        flock -n 9
        timestamp=$(date -u +%Y%m%dT%H%M%SZ)
        name="smartstock-$timestamp.zip"
        archive="$directory/$name"
        maintenance backup "$archive"
        (
            cd -- "$directory"
            sha256sum -- "$name" > "$name.sha256"
            sha256sum --check --status "$name.sha256"
        )
        find "$directory" -maxdepth 1 -type f -name 'smartstock-????????T??????Z.zip*' -mtime "+$retention" -delete
        printf '%s\n' "$archive"
        ;;
    restore)
        [[ $# == 3 && -f "$2" && -f "$2.sha256" && ! -e "$3" ]] ||
            { printf 'Use restore <archive.zip> <new-private-directory>.\n' >&2; exit 1; }
        archive=$(realpath -- "$2")
        directory=$(dirname -- "$archive")
        name=$(basename -- "$archive")
        expected=$(cut -d ' ' -f 1 -- "$archive.sha256")
        actual=$(sha256sum < "$archive")
        [[ $expected =~ ^[0-9a-f]{64}$ && ${actual%% *} == "$expected" ]] ||
            { printf 'Backup checksum mismatch.\n' >&2; exit 1; }
        [[ $name == *.zip ]] || exit 1
        mkdir -m 700 -- "$3"
        destination=$(cd -- "$3" && pwd -P)
        "$java_bin" -cp "$SMARTSTOCK_H2_JAR" org.h2.tools.Restore -file "$archive" -dir "$destination" -db recovered
        [[ -f "$destination/recovered.mv.db" ]] || { printf 'Expected one restored H2 database.\n' >&2; exit 1; }
        export SMARTSTOCK_MAINTENANCE_JDBC_URL="jdbc:h2:file:$destination/recovered;IFEXISTS=TRUE;ACCESS_MODE_DATA=r"
        maintenance verify
        printf '%s\n' "$destination/recovered.mv.db"
        ;;
    migrate)
        [[ $# == 2 && -f "$2" ]] || { printf 'Use migrate <migration.sql>.\n' >&2; exit 1; }
        maintenance migrate "$2"
        ;;
    verify)
        maintenance verify
        ;;
    *)
        printf 'Use h2-erp-maintenance.sh backup|restore|migrate|verify.\n' >&2
        exit 1
        ;;
esac
