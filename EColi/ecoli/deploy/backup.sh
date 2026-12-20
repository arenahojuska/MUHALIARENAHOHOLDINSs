#!/usr/bin/env bash
# Makes a zip of all suites, results, uploaded Excel files and accounts:
#   sudo bash backup.sh
# Then download it with the Lightsail browser terminal (the ⋮ menu at the top right > Download file).
set -euo pipefail
if [[ $EUID -ne 0 ]]; then echo "Please run with sudo: sudo bash backup.sh"; exit 1; fi
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="$HERE/qis-backup-$(date +%Y-%m-%d-%H%M).zip"
(cd /opt/qis && zip -qr "$OUT" data)
chown "$(stat -c %U "$HERE")" "$OUT"
echo "Backup saved: $OUT"
