// Utilitas murni VPSKu Bot: nomor telepon, penyamaran log, dan format waktu.

/**
 * Normalisasi nomor telepon ke format internasional tanpa tanda plus.
 * Menerima "0812...", "+62 812...", "62812...", atau JID WhatsApp.
 * Mengembalikan null bila tidak masuk akal sebagai nomor telepon.
 */
export function normalizePhone(input) {
  if (input === null || input === undefined) return null;
  let s = String(input).trim();
  // Buang bagian JID dan penanda perangkat, mis. 62812:3@s.whatsapp.net
  s = s.split('@')[0].split(':')[0];
  s = s.replace(/[\s().-]/g, '');
  if (s.startsWith('+')) s = s.slice(1);
  if (!/^\d+$/.test(s)) return null;
  if (s.startsWith('0')) s = '62' + s.slice(1);
  if (s.length < 9 || s.length > 15) return null;
  return s;
}

export function phoneToJid(phone) {
  const p = normalizePhone(phone);
  return p ? `${p}@s.whatsapp.net` : null;
}

export function jidToPhone(jid) {
  if (!jid) return null;
  return normalizePhone(String(jid));
}

/** Samarkan bagian tengah nomor: 6281234567890 -> 6281****90 */
export function maskPhone(input) {
  const p = normalizePhone(input);
  if (!p) return '***';
  if (p.length <= 6) return '***';
  return `${p.slice(0, 4)}****${p.slice(-2)}`;
}

/** Samarkan semua deretan digit panjang (nomor telepon) di dalam teks log. */
export function sanitizeLogText(text) {
  return String(text).replace(/\d{9,15}/g, (m) => maskPhone(m));
}

/** Format durasi milidetik menjadi teks Bahasa Indonesia yang ringkas. */
export function formatDuration(ms) {
  const totalSec = Math.max(0, Math.floor(ms / 1000));
  const d = Math.floor(totalSec / 86400);
  const h = Math.floor((totalSec % 86400) / 3600);
  const m = Math.floor((totalSec % 3600) / 60);
  const s = totalSec % 60;
  const parts = [];
  if (d) parts.push(`${d} hari`);
  if (h) parts.push(`${h} jam`);
  if (m) parts.push(`${m} menit`);
  if (s || parts.length === 0) parts.push(`${s} detik`);
  return parts.join(' ');
}

export function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

/** Cap waktu berkas: YYYYMMDD-HHmm dari tanggal lokal. */
export function fileStamp(date = new Date()) {
  const pad = (n) => String(n).padStart(2, '0');
  return (
    `${date.getFullYear()}${pad(date.getMonth() + 1)}${pad(date.getDate())}` +
    `-${pad(date.getHours())}${pad(date.getMinutes())}`
  );
}
