#!/usr/bin/env bash
set -euo pipefail

# Syncs Caddy's auto-renewed RSA-2048 Let's Encrypt certificate for VPN_DOMAIN
# into cloud-relay/certs/ and restarts sam-accel-ppp only when changed.
ENV_FILE="/opt/sammikroticai/cloud-relay/.env"
CADDY_CERT_ROOT="/var/lib/docker/volumes/cloud-relay_caddy_data/_data/caddy/certificates/acme-v02.api.letsencrypt.org-directory"
TARGET_DIR="/opt/sammikroticai/cloud-relay/certs"

VPN_DOMAIN="$(grep -E '^VPN_DOMAIN=' "$ENV_FILE" | cut -d'=' -f2- | tr -d ' "\r')"
if [[ -z "$VPN_DOMAIN" ]]; then
  echo "error: VPN_DOMAIN missing in $ENV_FILE" >&2
  exit 1
fi

SRC_CRT="$CADDY_CERT_ROOT/$VPN_DOMAIN/$VPN_DOMAIN.crt"
SRC_KEY="$CADDY_CERT_ROOT/$VPN_DOMAIN/$VPN_DOMAIN.key"

if [[ ! -s "$SRC_CRT" || ! -s "$SRC_KEY" ]]; then
  echo "error: Caddy cert not ready at $SRC_CRT" >&2
  exit 1
fi

# Verify RSA certificate so RouterOS v6 SSTP compatibility is preserved
if ! openssl x509 -in "$SRC_CRT" -text -noout | grep -q "Public Key Algorithm: rsaEncryption"; then
  echo "error: $SRC_CRT is not an RSA certificate" >&2
  exit 1
fi

mkdir -p "$TARGET_DIR"
chmod 700 "$TARGET_DIR"

CHANGED=0
if ! cmp -s "$SRC_CRT" "$TARGET_DIR/fullchain.pem" 2>/dev/null; then
  install -m 600 "$SRC_CRT" "$TARGET_DIR/fullchain.pem.tmp"
  mv -f "$TARGET_DIR/fullchain.pem.tmp" "$TARGET_DIR/fullchain.pem"
  CHANGED=1
fi
if ! cmp -s "$SRC_KEY" "$TARGET_DIR/privkey.pem" 2>/dev/null; then
  install -m 600 "$SRC_KEY" "$TARGET_DIR/privkey.pem.tmp"
  mv -f "$TARGET_DIR/privkey.pem.tmp" "$TARGET_DIR/privkey.pem"
  CHANGED=1
fi

if [[ "$CHANGED" -eq 1 ]]; then
  echo "Updated RSA VPN cert for $VPN_DOMAIN; restarting sam-accel-ppp"
  docker restart sam-accel-ppp >/dev/null
else
  echo "RSA VPN cert for $VPN_DOMAIN already up to date"
fi
