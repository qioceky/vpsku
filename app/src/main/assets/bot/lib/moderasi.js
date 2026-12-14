// Logika moderasi grup murni: antilink, antiflood, peringatan, sambutan.

// Tautan eksplisit maupun domain telanjang dengan TLD umum.
const LINK_RE =
  /(https?:\/\/\S+|www\.\S+|\b(?:chat\.whatsapp\.com|wa\.me|t\.me|bit\.ly|tinyurl\.com)\/\S+|\b[a-z0-9](?:[a-z0-9-]*[a-z0-9])?\.(?:com|net|org|id|io|me|link|xyz|site|online|info|co|gg|tv|app|store|shop|click|top)(?:\/\S*)?)/i;

export function containsLink(text) {
  if (!text) return false;
  return LINK_RE.test(String(text));
}

/**
 * Putuskan tindakan antilink untuk satu pesan.
 * Owner dan admin grup selalu bebas. Pelanggaran dicatat terpisah lewat
 * registerLinkViolation agar fungsi ini murni.
 */
export function evaluateAntilink({ text, enabled, isAdmin = false, isOwner = false } = {}) {
  if (!enabled || isAdmin || isOwner) return { action: 'allow', link: false };
  const link = containsLink(text);
  return { action: link ? 'delete' : 'allow', link };
}

/** Catat pelanggaran tautan; kembalikan jumlah pelanggaran pengguna ini. */
export function registerLinkViolation(group, userJid) {
  group.linkViolations[userJid] = (group.linkViolations[userJid] || 0) + 1;
  return group.linkViolations[userJid];
}

export function resetLinkViolations(group, userJid) {
  delete group.linkViolations[userJid];
}

// --- Peringatan (warn) ---

export const WARN_LIMIT = 3;

export function addWarn(group, userJid) {
  group.warns[userJid] = (group.warns[userJid] || 0) + 1;
  return group.warns[userJid];
}

export function getWarn(group, userJid) {
  return group.warns[userJid] || 0;
}

export function resetWarn(group, userJid) {
  const had = getWarn(group, userJid);
  delete group.warns[userJid];
  return had;
}

export function listWarns(group) {
  return Object.entries(group.warns)
    .filter(([, count]) => count > 0)
    .map(([userJid, count]) => ({ userJid, count }))
    .sort((a, b) => b.count - a.count);
}

// --- Antiflood: lebih dari `limit` pesan dalam `windowMs` dari pengirim sama ---

export class FloodTracker {
  constructor({ limit = 8, windowMs = 10_000 } = {}) {
    this.limit = limit;
    this.windowMs = windowMs;
    this.hits = new Map(); // kunci -> daftar cap waktu
  }

  /**
   * Catat satu pesan. Hasil { count, flooded }.
   * Bila flooded, jendela kunci itu dikosongkan agar peringatan tidak
   * berulang untuk setiap pesan berikutnya.
   */
  record(key, now = Date.now()) {
    const cutoff = now - this.windowMs;
    const list = (this.hits.get(key) || []).filter((t) => t > cutoff);
    list.push(now);
    const flooded = list.length > this.limit;
    if (flooded) {
      this.hits.delete(key);
    } else {
      this.hits.set(key, list);
    }
    return { count: list.length, flooded };
  }

  reset(key) {
    if (key === undefined) this.hits.clear();
    else this.hits.delete(key);
  }
}

export function welcomeText(groupName, userPhones) {
  const mentions = userPhones.map((p) => `@${p}`).join(' ');
  return (
    `Selamat datang ${mentions} di grup *${groupName || 'ini'}*.\n` +
    'Perkenalkan diri secukupnya dan patuhi aturan grup ya.'
  );
}
