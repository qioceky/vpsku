#!/bin/bash
# VPSKu - pasang Node.js + npm dari repositori Debian (idempoten)
set -u
export DEBIAN_FRONTEND=noninteractive
if command -v node >/dev/null 2>&1 && command -v npm >/dev/null 2>&1; then
  echo "[vpsku] Node.js sudah terpasang: $(node --version)"
else
  echo "[vpsku] memasang Node.js + npm..."
  apt-get install -y --no-install-recommends nodejs npm || exit 1
fi
node --version
npm --version
echo "[vpsku] Node.js siap"
