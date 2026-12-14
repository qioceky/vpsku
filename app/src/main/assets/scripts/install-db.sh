#!/bin/bash
# VPSKu - pasang MariaDB (idempoten, hanya 127.0.0.1)
set -u
export DEBIAN_FRONTEND=noninteractive
if command -v mariadbd >/dev/null 2>&1 || command -v mysqld >/dev/null 2>&1; then
  echo "[vpsku] MariaDB sudah terpasang"
else
  echo "[vpsku] memasang MariaDB..."
  apt-get install -y --no-install-recommends mariadb-server mariadb-client || exit 1
fi
mkdir -p /run/mysqld /var/lib/mysql /root/.vpsku/logs
if [ ! -d /var/lib/mysql/mysql ]; then
  echo "[vpsku] inisialisasi data MariaDB..."
  mariadb-install-db --user=root --datadir=/var/lib/mysql --auth-root-authentication-method=normal --skip-test-db || exit 1
fi
echo "[vpsku] MariaDB siap di 127.0.0.1:3306"
