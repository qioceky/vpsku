#!/bin/bash
# VPSKu - pasang nginx + PHP-FPM (idempoten)
set -u
export DEBIAN_FRONTEND=noninteractive
if command -v nginx >/dev/null 2>&1 && ls /usr/sbin/php-fpm* >/dev/null 2>&1; then
  echo "[vpsku] nginx + PHP-FPM sudah terpasang"
else
  echo "[vpsku] memasang nginx + PHP-FPM..."
  apt-get install -y --no-install-recommends nginx php-fpm php-cli php-mysql php-mbstring php-xml php-curl php-zip php-gd || exit 1
fi
mkdir -p /etc/vpsku /run/php /var/log/nginx /var/lib/nginx/body /var/lib/nginx/fastcgi /var/lib/nginx/proxy /var/lib/nginx/scgi /var/lib/nginx/uwsgi /var/www/html
cat > /etc/vpsku/nginx.conf <<'CONF'
user root;
worker_processes 1;
pid /run/nginx-vpsku.pid;
error_log /root/.vpsku/logs/nginx-error.log warn;
events { worker_connections 256; }
http {
    include /etc/nginx/mime.types;
    default_type application/octet-stream;
    access_log /root/.vpsku/logs/nginx-access.log;
    client_max_body_size 64m;
    client_body_temp_path /var/lib/nginx/body;
    fastcgi_temp_path /var/lib/nginx/fastcgi;
    proxy_temp_path /var/lib/nginx/proxy;
    scgi_temp_path /var/lib/nginx/scgi;
    uwsgi_temp_path /var/lib/nginx/uwsgi;
    server {
        listen 8080;
        listen [::]:8080;
        server_name _;
        root /var/www/html;
        index index.php index.html;
        location / { try_files $uri $uri/ =404; }
        location ~ \.php$ {
            include /etc/nginx/fastcgi_params;
            fastcgi_param SCRIPT_FILENAME $document_root$fastcgi_script_name;
            fastcgi_pass unix:/run/php/php-fpm.sock;
        }
        location ~ /\.ht { deny all; }
    }
}
CONF
# Samakan socket PHP-FPM dengan nginx
for pool in /etc/php/*/fpm/pool.d/www.conf; do
  [ -f "$pool" ] || continue
  sed -i 's|^listen = .*|listen = /run/php/php-fpm.sock|' "$pool"
  sed -i 's|^;*listen.owner = .*|listen.owner = root|' "$pool"
  sed -i 's|^;*listen.group = .*|listen.group = root|' "$pool"
  sed -i 's|^;*listen.mode = .*|listen.mode = 0660|' "$pool"
done
nginx -t -c /etc/vpsku/nginx.conf || exit 1
echo "[vpsku] web siap di port 8080"
