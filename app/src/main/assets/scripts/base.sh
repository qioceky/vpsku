#!/bin/bash
# VPSKu - penyiapan dasar Debian (tulisan sendiri, idempoten)
set -u
export DEBIAN_FRONTEND=noninteractive
mkdir -p /usr/sbin
printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d
chmod +x /usr/sbin/policy-rc.d
mkdir -p /root/.vpsku/logs /var/www/html /run/php /run/mysqld /run/sshd
if [ ! -f /var/www/html/index.php ]; then
  cat > /var/www/html/index.php <<'PHP'
<?php
header('Content-Type: text/html; charset=utf-8');
$waktu = date('d-m-Y H:i:s');
$php = phpversion();
echo "<!doctype html><html lang=\"id\"><head><meta charset=\"utf-8\">";
echo "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">";
echo "<title>Server VPSKu</title></head><body style=\"font-family:monospace;background:#070b09;color:#e8f5ee;padding:24px\">";
echo "<h1>&gt;_ Server VPSKu berjalan</h1>";
echo "<p>Waktu server: " . htmlspecialchars($waktu) . "</p>";
echo "<p>PHP: " . htmlspecialchars($php) . "</p>";
echo "<p>Letakkan berkas situsmu di /var/www/html lewat Terminal.</p>";
echo "</body></html>";
PHP
fi
echo "[vpsku] apt-get update..."
apt-get update -y || { echo "[vpsku] apt update gagal, periksa koneksi/DNS"; exit 1; }
echo "[vpsku] memasang paket dasar..."
apt-get install -y --no-install-recommends ca-certificates curl procps psmisc iproute2 net-tools nano || exit 1
echo "[vpsku] dasar selesai"
