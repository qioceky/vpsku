#!/bin/bash
# VPSKu - pasang OpenSSH (idempoten). Kata sandi diatur aplikasi lewat env, tidak ditulis di berkas ini.
set -u
export DEBIAN_FRONTEND=noninteractive
if [ -x /usr/sbin/sshd ]; then
  echo "[vpsku] OpenSSH sudah terpasang"
else
  echo "[vpsku] memasang OpenSSH..."
  apt-get install -y --no-install-recommends openssh-server || exit 1
fi
mkdir -p /etc/vpsku /run/sshd /root/.ssh
chmod 700 /root/.ssh
ssh-keygen -A >/dev/null 2>&1 || true
BIND="${VPSKU_SSH_BIND:-0.0.0.0}"
cat > /etc/vpsku/sshd_config <<CONF
Port 2222
ListenAddress $BIND
Protocol 2
HostKey /etc/ssh/ssh_host_ed25519_key
HostKey /etc/ssh/ssh_host_rsa_key
PermitRootLogin yes
PasswordAuthentication yes
ChallengeResponseAuthentication no
UsePAM no
PidFile /run/sshd-vpsku.pid
AuthorizedKeysFile .ssh/authorized_keys
Subsystem sftp /usr/lib/openssh/sftp-server
MaxAuthTries 4
LoginGraceTime 30
CONF
if [ -n "${VPSKU_SSH_PASSWORD:-}" ]; then
  printf 'root:%s\n' "$VPSKU_SSH_PASSWORD" | chpasswd || { echo "[vpsku] gagal mengatur kata sandi SSH"; exit 1; }
  echo "[vpsku] kata sandi SSH diperbarui"
fi
/usr/sbin/sshd -t -f /etc/vpsku/sshd_config || exit 1
echo "[vpsku] SSH siap di $BIND:2222"
