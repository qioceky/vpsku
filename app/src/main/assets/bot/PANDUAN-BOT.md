# Panduan VPSKu Bot

Bot WhatsApp pendamping VPSKu. Semua perintah diawali titik (`.`), ketik
`.menu` di chat untuk melihat daftar lengkapnya.

## Menyalakan pertama kali

1. Isi nomor WhatsApp bot (format `62xxx`) di aplikasi VPSKu.
2. Nyalakan bot. Log akan mencetak baris `KODE PAIRING: XXXX-XXXX`.
3. Di WhatsApp nomor bot: **Perangkat tertaut → Tautkan perangkat →
   Tautkan dengan nomor telepon**, lalu masukkan kode 8 digit itu.
4. Setelah terhubung, sesi tersimpan dan bot tidak minta kode lagi.
   Owner bawaan adalah nomor bot sendiri; ganti dengan `.setowner`.

Kalau pairing ditolak beruntun (kode 401), bot menahan permintaan kode baru
beberapa menit demi keamanan nomor. Tunggu masa tunggu di log selesai,
jangan menyalakan-matikan bot berulang-ulang.

## Perintah yang sering dipakai

- `.ping`, `.info`, `.runtime`, `.owner` — cek keadaan bot.
- `.ingatkan 30 minum obat` — bot mengingatkan 30 menit lagi di chat itu.
- `.catat <teks>`, `.catatan`, `.hapuscatatan <nomor>` — catatan per chat.
- `.addreply halo | Hai juga!` — kata kunci `halo` dibalas otomatis.
  Lihat daftarnya dengan `.listreply`, hapus dengan `.delreply halo`.

## Moderasi grup

Bot harus jadi **admin grup** agar bisa menghapus pesan dan mengeluarkan
anggota. Pengaturan per grup, hanya admin/owner yang bisa mengubah:

- `.antilink on` — pesan berisi tautan dari anggota biasa dihapus;
  pelanggaran ke-3 dikeluarkan.
- `.antiflood on` — lebih dari 8 pesan dalam 10 detik dari orang yang sama
  dihapus dan diperingatkan.
- `.welcome on` — anggota baru disambut.
- `.warn @anggota`, `.listwarn`, `.delwarn @anggota` — peringatan manual;
  3 peringatan berarti dikeluarkan.
- `.kick`, `.promote`, `.demote`, `.tagall <teks>`, `.grupinfo`.

Owner dan admin grup bebas dari moderasi otomatis.

## Broadcast (owner)

1. `.broadcast <teks pengumuman>` — bot menampilkan ringkasan dan kode
   konfirmasi 4 digit.
2. `.broadcast konfirmasi <kode>` dalam 60 detik untuk menjalankan.

Broadcast hanya ke grup tempat bot menjadi anggota, maksimal 20 grup,
dengan jeda acak 3–6 detik antar grup.

## Backup dan restore sesi (owner)

Backup terenkripsi kata sandi (AES-256-GCM). Atur kata sandi lewat
`VPSKU_BACKUP_PASSWORD` (minimal 8 karakter) di lingkungan bot, lalu ketik
`.backup`. Berkas `backup-YYYYMMDD-HHmm.vpskubak` dibuat di folder bot dan
**tidak** dikirim lewat chat — ambil sendiri dari folder bot.

Restore manual:

1. Hentikan bot.
2. Salin berkas `.vpskubak` ke folder bot.
3. Isi `VPSKU_BACKUP_PASSWORD` dengan kata sandi saat backup dibuat.
4. Jalankan `node bot.js --restore backup-YYYYMMDD-HHmm.vpskubak`.
5. Nyalakan lagi bot; sesi lama terpakai tanpa pairing ulang.

Jangan membagikan berkas backup beserta kata sandinya ke siapa pun:
siapa pun yang memegang keduanya bisa mengambil alih sesi WhatsApp bot.
