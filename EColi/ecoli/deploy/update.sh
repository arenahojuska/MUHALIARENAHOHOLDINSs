#!/usr/bin/env bash
# Installs a new version: upload the new test-case-manager.jar to /home/ubuntu, then run
#   sudo bash update.sh
# Your data (/opt/qis/data) is not touched. A copy of the previous version is kept as .previous.jar.
set -euo pipefail
if [[ $EUID -ne 0 ]]; then echo "Please run with sudo: sudo bash update.sh"; exit 1; fi
HERE="$(cd "$(dirname "$0")" && pwd)"
[[ -f "$HERE/test-case-manager.jar" ]] || { echo "Upload the new test-case-manager.jar to $HERE first."; exit 1; }
cp /opt/qis/test-case-manager.jar /opt/qis/test-case-manager.previous.jar
install -m 644 -o qis -g qis "$HERE/test-case-manager.jar" /opt/qis/test-case-manager.jar
systemctl restart qis
echo "Updated and restarted. Log: sudo journalctl -u qis -f"
echo "To go back: sudo cp /opt/qis/test-case-manager.previous.jar /opt/qis/test-case-manager.jar && sudo systemctl restart qis"
