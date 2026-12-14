// Basis data JSON sederhana dengan penulisan atomik dan cadangan .bak.
import fs from 'node:fs';
import path from 'node:path';

export function defaultDb() {
  return {
    owner: null, // nomor owner format 62xxx, atau null sebelum terpasang
    groups: {}, // jid grup -> { antilink, antiflood, welcome, warns, linkViolations }
    replies: {}, // kata kunci huruf kecil -> teks balasan
    reminders: [], // { id, chatJid, userJid, text, dueAt, createdAt }
    notes: {}, // jid chat -> [{ id, text, by, at }]
    meta: {
      waVersion: null, // versi WA Web terakhir yang berhasil dipakai
      pairing: { consecutive401: 0, cooldownUntil: 0, last401At: 0 },
    },
  };
}

export function defaultGroup() {
  return {
    antilink: false,
    antiflood: false,
    welcome: false,
    warns: {},
    linkViolations: {},
  };
}

/** Pastikan bentuk data lengkap walau berkas lama/kurang kolom. */
export function normalizeDb(raw) {
  const db = defaultDb();
  if (!raw || typeof raw !== 'object') return db;
  if (typeof raw.owner === 'string') db.owner = raw.owner;
  if (raw.groups && typeof raw.groups === 'object') {
    for (const [jid, g] of Object.entries(raw.groups)) {
      db.groups[jid] = { ...defaultGroup(), ...(g && typeof g === 'object' ? g : {}) };
      if (!db.groups[jid].warns || typeof db.groups[jid].warns !== 'object') db.groups[jid].warns = {};
      if (!db.groups[jid].linkViolations || typeof db.groups[jid].linkViolations !== 'object') {
        db.groups[jid].linkViolations = {};
      }
    }
  }
  if (raw.replies && typeof raw.replies === 'object') db.replies = { ...raw.replies };
  if (Array.isArray(raw.reminders)) db.reminders = raw.reminders.filter((r) => r && r.dueAt);
  if (raw.notes && typeof raw.notes === 'object') db.notes = { ...raw.notes };
  if (raw.meta && typeof raw.meta === 'object') {
    if (Array.isArray(raw.meta.waVersion)) db.meta.waVersion = raw.meta.waVersion;
    if (raw.meta.pairing && typeof raw.meta.pairing === 'object') {
      db.meta.pairing = { ...db.meta.pairing, ...raw.meta.pairing };
    }
  }
  return db;
}

function tryReadJson(file) {
  try {
    return JSON.parse(fs.readFileSync(file, 'utf8'));
  } catch {
    return undefined;
  }
}

/**
 * Muat db.json; bila berkas utama rusak/hilang, pakai db.json.bak.
 * Hasil: { db, source: 'main' | 'bak' | 'new' }
 */
export function loadDbWithInfo(filePath) {
  const main = tryReadJson(filePath);
  if (main !== undefined) return { db: normalizeDb(main), source: 'main' };
  const bak = tryReadJson(`${filePath}.bak`);
  if (bak !== undefined) return { db: normalizeDb(bak), source: 'bak' };
  return { db: defaultDb(), source: 'new' };
}

export function loadDb(filePath) {
  return loadDbWithInfo(filePath).db;
}

/**
 * Simpan atomik: tulis berkas sementara -> fsync -> berkas lama menjadi .bak
 * -> rename sementara menjadi utama -> fsync folder. Melempar error bila gagal
 * agar pemanggil mencatatnya (tidak ditelan diam-diam).
 */
export function saveDb(filePath, db) {
  const dir = path.dirname(filePath);
  fs.mkdirSync(dir, { recursive: true });
  const tmp = `${filePath}.tmp-${process.pid}`;
  const data = JSON.stringify(db, null, 2);
  const fd = fs.openSync(tmp, 'w');
  try {
    fs.writeSync(fd, data);
    fs.fsyncSync(fd);
  } finally {
    fs.closeSync(fd);
  }
  try {
    if (fs.existsSync(filePath)) fs.renameSync(filePath, `${filePath}.bak`);
    fs.renameSync(tmp, filePath);
  } catch (err) {
    try { fs.unlinkSync(tmp); } catch { /* berkas sementara mungkin sudah berpindah */ }
    throw err;
  }
  // fsync folder agar rename awet; abaikan bila platform tidak mendukung.
  try {
    const dfd = fs.openSync(dir, 'r');
    try { fs.fsyncSync(dfd); } finally { fs.closeSync(dfd); }
  } catch { /* tidak fatal */ }
}

export function getGroup(db, groupJid) {
  if (!db.groups[groupJid]) db.groups[groupJid] = defaultGroup();
  return db.groups[groupJid];
}

// --- Cooldown pairing setelah penolakan 401 beruntun ---

// 401 pertama dianggap wajar (mis. sesi dicabut); mulai yang kedua beruntun
// pairing baru ditahan agar tidak memicu pembatasan dari WhatsApp.
const COOLDOWN_STEPS_MS = [0, 0, 60_000, 300_000, 900_000];

export function record401(db, now = Date.now()) {
  const p = db.meta.pairing;
  p.consecutive401 += 1;
  p.last401At = now;
  const step = COOLDOWN_STEPS_MS[Math.min(p.consecutive401, COOLDOWN_STEPS_MS.length - 1)];
  p.cooldownUntil = step > 0 ? now + step : 0;
  return { consecutive401: p.consecutive401, cooldownMs: step, cooldownUntil: p.cooldownUntil };
}

export function clear401(db) {
  db.meta.pairing.consecutive401 = 0;
  db.meta.pairing.cooldownUntil = 0;
}

export function pairingCooldown(db, now = Date.now()) {
  const until = db.meta.pairing.cooldownUntil || 0;
  const remainingMs = Math.max(0, until - now);
  return { active: remainingMs > 0, remainingMs, cooldownUntil: until };
}
