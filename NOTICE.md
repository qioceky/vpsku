# NOTICE — komponen pihak ketiga VPSKu

VPSKu adalah aplikasi clean-room: seluruh kode Java, script layanan, bot
WhatsApp, teks, dan ikon ditulis dari nol untuk project ini. Tidak ada kode,
aset, atau branding dari aplikasi lain yang disalin.

Komponen terbuka yang dibundel, beserta asal dan lisensinya:

## proot 5.1.107.105 (GPL-2.0)

Biner `libproot.so` dan `libproot-loader.so` (arm64-v8a dan armeabi-v7a)
diambil dari paket resmi Termux, bukan dari APK aplikasi lain:

- Sumber: https://packages.termux.dev/apt/termux-main
- Paket `proot_5.1.107.105_aarch64.deb`,
  SHA-256 `da329490a50b9708d3be17357013cb3cd1c20b84c1849b51d437cb19ea2b1439`
  (cocok dengan indeks paket resmi saat diambil, 14 Desember 2026)
- Paket `proot_5.1.107.105_arm.deb`,
  SHA-256 `6f09d7c90c516b1d83a4260fa7cb6735d3b80bb672b2a7a94cecb2f72382d72e`
- SHA-256 biner hasil ekstrak:
  - arm64 libproot.so `cc40ca2e090178eee6a5a2fa59105cf394e8c83230315abc8aa2aacc56136826`
  - arm64 loader `1da54355333cca3fb6ee10e3b82a24df24fb230c99241ce83809bf9e240609b5`
  - arm libproot.so `7db78b36d0ad173da0fa62d3130dd7c6e0a5fb2bd5c317ffaffccb6529372901`
  - arm loader `7c3d9f74b8c8a87c46766d8bbeebeabf24cc4de507690ab04ba7f0190a598500`
- Kode sumber proot: https://github.com/proot-me/proot (GPL-2.0)

## libtalloc 2.5.0 (GPL-3.0)

- Paket resmi Termux `libtalloc_2.5.0_aarch64.deb`,
  SHA-256 `556591f43bb773ad8777e1a29522640866a55f95dab71914418b94a8c58ad5a7`
- Paket resmi Termux `libtalloc_2.5.0_arm.deb`,
  SHA-256 `98ace4f1fcbb04b75e859a12b689a9ae4ac91ff8fd34ab221e5359c95ba47f52`
- Kode sumber: https://talloc.samba.org/

## libandroid-shmem 0.7

- Paket resmi Termux `libandroid-shmem_0.7_aarch64.deb`,
  SHA-256 `0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6`
- Paket resmi Termux `libandroid-shmem_0.7_arm.deb`,
  SHA-256 `5832fd11dca9be2a288dd8fbc2b2799b289c812c7a8764f1f8234c425aa64ce5`
- Kode sumber: https://github.com/termux/libandroid-shmem

## XZ for Java 1.10 (domain publik)

Dependensi Gradle `org.tukaani:xz:1.10` untuk ekstraksi rootfs.
https://tukaani.org/xz/java.html

## Bot WhatsApp

- Baileys `@whiskeysockets/baileys` 6.7.24 (MIT), dipin persis beserta
  `package-lock.json`: https://github.com/WhiskeySockets/Baileys
- pino 9.14.0 (MIT): https://github.com/pinojs/pino

Baileys adalah klien WhatsApp tidak resmi. Pemakaian bot berisiko nomor
dibatasi atau diblokir WhatsApp; gunakan nomor khusus bot.

## Rootfs Debian

Tidak dibundel. Aplikasi mengunduh rootfs Debian bookworm dari
https://images.linuxcontainers.org/ saat pengguna memasang Debian, lalu
memverifikasi SHA-256 terhadap berkas SHA256SUMS pada folder rilis yang sama
sebelum mengekstrak. Paket di dalam Debian (nginx, PHP, MariaDB, OpenSSH,
Node.js) berasal dari repositori resmi Debian dan tunduk pada lisensi
masing-masing.
