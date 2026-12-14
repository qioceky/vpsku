// Konfirmasi broadcast dua langkah: ringkasan + kode 4 digit berlaku 60 detik.
import crypto from 'node:crypto';

export const BROADCAST_MAX_GROUPS = 20;
export const BROADCAST_CODE_TTL_MS = 60_000;

/** Jeda acak antar grup 3-6 detik agar tidak terlihat seperti spam. */
export function broadcastDelayMs(rng = Math.random) {
  return 3000 + Math.floor(rng() * 3001);
}

export class BroadcastConfirmation {
  constructor({ ttlMs = BROADCAST_CODE_TTL_MS, maxGroups = BROADCAST_MAX_GROUPS } = {}) {
    this.ttlMs = ttlMs;
    this.maxGroups = maxGroups;
    this.pending = null; // { ownerJid, text, groupLimit, code, expiresAt }
  }

  /**
   * Langkah pertama: daftarkan broadcast yang menunggu konfirmasi.
   * Jumlah grup dibatasi maxGroups; kelebihan ditandai truncated.
   * codeOverride hanya untuk pengujian.
   */
  request({ ownerJid, text, groupCount, now = Date.now(), codeOverride = null }) {
    if (!text || !String(text).trim()) return { ok: false, reason: 'teks-kosong' };
    if (!groupCount || groupCount < 1) return { ok: false, reason: 'tidak-ada-grup' };
    const code = codeOverride || String(crypto.randomInt(0, 10000)).padStart(4, '0');
    const groupLimit = Math.min(groupCount, this.maxGroups);
    this.pending = {
      ownerJid,
      text: String(text).trim(),
      groupLimit,
      code,
      expiresAt: now + this.ttlMs,
    };
    return {
      ok: true,
      code,
      expiresAt: this.pending.expiresAt,
      groupLimit,
      truncated: groupCount > this.maxGroups,
    };
  }

  /**
   * Langkah kedua: cocokkan kode. Sekali pakai; kedaluwarsa ditolak dan
   * pendaftaran dibersihkan.
   */
  confirm({ ownerJid, code, now = Date.now() }) {
    const p = this.pending;
    if (!p) return { ok: false, reason: 'tidak-ada-pending' };
    if (now > p.expiresAt) {
      this.pending = null;
      return { ok: false, reason: 'kedaluwarsa' };
    }
    if (p.ownerJid !== ownerJid) return { ok: false, reason: 'bukan-owner' };
    if (String(code).trim() !== p.code) return { ok: false, reason: 'kode-salah' };
    this.pending = null;
    return { ok: true, text: p.text, groupLimit: p.groupLimit };
  }

  clear() {
    this.pending = null;
  }
}
