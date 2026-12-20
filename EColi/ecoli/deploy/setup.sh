#!/usr/bin/env bash
# One-time setup of QIS Test Case Manager on a fresh Ubuntu 22.04/24.04 server (AWS Lightsail).
#
# Before running, upload to your home folder (/home/ubuntu):
#   test-case-manager.jar   (required: from target/ after "mvn package")
#   setup.sh, qis.service, Caddyfile, update.sh, backup.sh   (this deploy folder)
#   data.zip                (optional: your existing "data" folder, zipped, to keep your suites)
#   keys.properties         (needed for test case generation: holds the Groq API key)
#
# Run:   sudo bash setup.sh                     -> uses <your-ip>.sslip.io as the web address
#   or:  sudo bash setup.sh qis.yourdomain.com  -> uses your own domain (point it at the server first)
set -euo pipefail

if [[ $EUID -ne 0 ]]; then echo "Please run with sudo: sudo bash setup.sh"; exit 1; fi
HERE="$(cd "$(dirname "$0")" && pwd)"
JAR="$HERE/test-case-manager.jar"
[[ -f "$JAR" ]] || { echo "test-case-manager.jar is missing from $HERE. Upload it first."; exit 1; }

IP="$(curl -fsS https://checkip.amazonaws.com | tr -d '[:space:]')"
SITE="${1:-${IP//./-}.sslip.io}"
echo "==> Web address will be: https://$SITE"

echo "==> Adding 1 GB of swap (keeps the small server stable when reading big Excel files)"
if ! swapon --show | grep -q /swapfile; then
  fallocate -l 1G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
  grep -q '/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

echo "==> Installing Java 17, Caddy, zip and unzip"
export DEBIAN_FRONTEND=noninteractive
apt-get update -y
apt-get install -y openjdk-17-jre-headless unzip zip curl gnupg
if ! apt-get install -y caddy; then
  echo "==> Caddy isn't in this Ubuntu's own list; adding Caddy's official package source"
  curl -1sLf https://dl.cloudsmith.io/public/caddy/stable/gpg.key | gpg --dearmor -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
  curl -1sLf https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt > /etc/apt/sources.list.d/caddy-stable.list
  apt-get update -y && apt-get install -y caddy
fi

echo "==> Creating the app user and folders"
id qis >/dev/null 2>&1 || useradd --system --home /opt/qis --shell /usr/sbin/nologin qis
mkdir -p /opt/qis/data
install -m 644 "$JAR" /opt/qis/test-case-manager.jar
if [[ -f "$HERE/data.zip" && ! -f /opt/qis/data/suites.json ]]; then
  echo "==> Restoring your data from data.zip"
  TMP="$(mktemp -d)"; unzip -q "$HERE/data.zip" -d "$TMP"
  SRC="$TMP"; [[ -d "$TMP/data" ]] && SRC="$TMP/data"
  cp -r "$SRC"/. /opt/qis/data/; rm -rf "$TMP"
fi
if [[ -f "$HERE/keys.properties" && ! -f /opt/qis/keys.properties ]]; then
  echo "==> Installing keys.properties"
  install -m 600 "$HERE/keys.properties" /opt/qis/keys.properties
fi
chown -R qis:qis /opt/qis

echo "==> Installing the service (starts on boot, restarts if it stops)"
install -m 644 "$HERE/qis.service" /etc/systemd/system/qis.service
systemctl daemon-reload
systemctl enable --now qis

echo "==> Setting up HTTPS with Caddy"
sed "s|^SITE_ADDRESS|$SITE|" "$HERE/Caddyfile" > /etc/caddy/Caddyfile
systemctl enable caddy
systemctl restart caddy

echo "==> Waiting for the app to start"
for i in $(seq 1 60); do
  if curl -fsS -o /dev/null http://127.0.0.1:8080/; then break; fi; sleep 2
done

echo
echo "Done. Open https://$SITE"
echo "If the page doesn't load, check that port 443 (HTTPS) is open in Lightsail: Networking > IPv4 Firewall."
echo "App log:  sudo journalctl -u qis -f"
