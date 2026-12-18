#!/usr/bin/env bash
set -euo pipefail

# SamMikrotik Cloud Relay - Ubuntu 24.04 LTS Bootstrap Installer
if [[ $EUID -ne 0 ]]; then
  echo "Run as root: sudo bash deploy/install-ubuntu.sh"
  exit 1
fi

apt-get update
DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
  ca-certificates curl gnupg wireguard wireguard-tools nftables gettext-base

# Install Docker Engine + Compose plugin if missing
if ! command -v docker >/dev/null 2>&1; then
  curl -fsSL https://get.docker.com | sh
fi

# Generate WireGuard server keys if wg0.conf does not exist yet
mkdir -p /etc/wireguard
if [[ ! -f /etc/wireguard/wg0.conf ]]; then
  WG_PRIV=$(wg genkey)
  WG_PUB=$(printf "%s" "$WG_PRIV" | wg pubkey)
  sed "s|__WG_SERVER_PRIVATE_KEY__|$WG_PRIV|g" deploy/wg0.conf.template > /etc/wireguard/wg0.conf
  chmod 600 /etc/wireguard/wg0.conf
  echo "============================================================"
  echo "Generated WireGuard Server Public Key:"
  echo "WG_SERVER_PUBLIC_KEY=$WG_PUB"
  echo "Add this value to your .env file before starting docker compose!"
  echo "============================================================"
fi

systemctl enable wg-quick@wg0
systemctl restart wg-quick@wg0

# Apply strict nftables isolation (blocks client-to-client & internet forwarding)
cp deploy/nftables.conf /etc/nftables.conf
systemctl enable nftables
systemctl restart nftables

mkdir -p secrets certs
chmod 700 secrets certs

echo "Setup complete. Next steps:"
echo "1. Copy .env.example -> .env and fill RELAY_DOMAIN, VPN_DOMAIN, FIREBASE_PROJECT_ID, WG_SERVER_PUBLIC_KEY"
echo "2. Place your Firebase service account JSON at ./secrets/firebase-sa.json"
echo "3. Run: docker compose up -d --build"
