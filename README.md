# VPSKu

Server Debian lokal dan bot WhatsApp di HP Android, gaya Terminal Hidup.
Clean-room: seluruh kode, script, bot, teks, dan ikon ditulis dari nol.
Tanpa gerbang aktivasi, tanpa akun, tanpa anti-tamper.

## Fitur v0.1.0

- **Debian bookworm via proot** (non-root): unduh rootfs resmi
  images.linuxcontainers.org dengan resume, verifikasi SHA-256, ekstrak aman
  (path traversal ditolak). Hapus/reset rootfs tidak menyentuh sesi bot karena
  sesi disimpan terpisah di luar rootfs dan di-bind ke `/root/vpsku-bot`.
- **Terminal** mono dengan riwayat perintah, tombol cepat, log per layanan,
  salin dan bersihkan log.
- **Layanan**: nginx + PHP-FPM (8080), MariaDB (hanya 127.0.0.1:3306),
  OpenSSH (2222, kata sandi min. 10 karakter, opsi bind 127.0.0.1 saja),
  Node.js untuk bot. Script instalasi idempoten, status dari proses dan port
  nyata, auto-restart maks. 5 kali.
- **Bot WhatsApp** tulisan sendiri (Node.js + Baileys 6.7.24 dipin persis +
  lockfile): pairing kode 8 digit, sesi persisten, auto-reconnect dengan
  cooldown anti-401, 27 perintah (menu, ping, moderasi antilink/antiflood,
  warn/kick/promote/demote, welcome, autoreply, pengingat, catatan, broadcast
  berkonfirmasi dengan jeda dan batas, backup sesi terenkripsi AES-256-GCM).
- **Beranda** dengan pita status hidup (server, bot, IP LAN, uptime),
  RAM/storage nyata, dan peringatan keamanan.
- **Pengaturan**: PIN kunci opsional (PBKDF2 + rate-limit), kurangi animasi,
  cek update GitHub Releases, ekspor/impor pengaturan tanpa sesi atau kata
  sandi, log crash, tentang dan lisensi.
- Foreground service tipe specialUse dengan izin pasangannya, notifikasi
  status dengan aksi Stop, WakeLock ber-timeout, cleartext mati, backup
  aplikasi tidak menyertakan sesi bot.

Mode root/chroot dan tema terang direncanakan tahap berikut.

## Cara pakai singkat

1. Buka Beranda, ketuk **Pasang Debian** (unduhan sekitar 90 MB, perlu ruang
   kosong minimal 900 MB).
2. Di tab Layanan, pasang dan nyalakan Web, MariaDB, atau SSH sesuai kebutuhan.
3. Di tab Bot, isi nomor bot format 62, pasang bot, nyalakan, lalu masukkan
   kode pairing di WhatsApp (Perangkat tertaut, Tautkan dengan nomor telepon).
4. Ketik `.menu` di chat untuk daftar perintah bot.

Peringatan: Baileys adalah klien WhatsApp tidak resmi; nomor bot bisa
dibatasi WhatsApp. Gunakan nomor khusus bot. Sesi bot adalah kunci akun:
jangan bagikan folder sesi, gunakan backup terenkripsi.

## Build

Build rilis hanya lewat GitHub Actions (workflow `build-vpsku`): harness bot
`node --test tools/bot-test/*.test.js`, lalu Gradle `assembleRelease` dengan
keystore tetap dari secret repo. Package `id.vpsku`, minSdk 24, targetSdk 34,
ABI arm64-v8a dan armeabi-v7a.

Komponen pihak ketiga dan lisensinya: lihat [NOTICE.md](NOTICE.md).
