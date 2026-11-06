#!/usr/bin/env bash
# Run on the update server (190). Idempotent.
set -euo pipefail
ROOT=/opt/quantlink-fin/updates
CERT=/etc/pki/tls/certs/quantlink-fin-update.crt
KEY=/etc/pki/tls/private/quantlink-fin-update.key

mkdir -p "$ROOT/releases" "$ROOT/web"

if [ ! -f "$CERT" ]; then
  openssl req -x509 -newkey rsa:2048 -nodes -days 825 \
    -keyout "$KEY" -out "$CERT" \
    -subj "/CN=$(hostname -I | awk '{print $1}')/O=quantlink-fin/OU=update"
fi

install -m 0644 "$(dirname "$0")/nginx.conf" /etc/nginx/conf.d/quantlink-fin-update.conf
nginx -t
systemctl reload nginx
chcon -Rt httpd_sys_content_t "$ROOT" 2>/dev/null || true
firewall-cmd --permanent --add-port=8443/tcp >/dev/null 2>&1 || true
firewall-cmd --reload >/dev/null 2>&1 || true
echo "update server ready: https://$(hostname -I | awk '{print $1}'):8443/"
