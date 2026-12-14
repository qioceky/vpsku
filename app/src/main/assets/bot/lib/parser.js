// Parser perintah teks murni, tanpa ketergantungan pada Baileys.
import { normalizePhone, phoneToJid } from './util.js';

export const PREFIX = '.';

/** Ambil mention berbentuk @62812... dari teks. Hasil: daftar nomor ternormalisasi. */
export function extractMentions(text) {
  if (!text) return [];
  const found = [];
  for (const match of String(text).matchAll(/@(\+?\d[\d\s-]{7,}\d)/g)) {
    const phone = normalizePhone(match[1]);
    if (phone && !found.includes(phone)) found.push(phone);
  }
  return found;
}

/**
 * Urai pesan menjadi perintah. Mengembalikan null bila bukan perintah.
 * Hasil: { name, args, argsText, mentions }
 * - name: huruf kecil tanpa prefix, mis. "ping"
 * - args: argumen terpisah spasi (kutip ganda dihormati)
 * - argsText: sisa teks apa adanya setelah nama perintah
 * - mentions: nomor dari mention @... di dalam teks
 */
export function parseCommand(text, prefix = PREFIX) {
  if (typeof text !== 'string') return null;
  const trimmed = text.trim();
  if (!trimmed.startsWith(prefix)) return null;
  const body = trimmed.slice(prefix.length).trim();
  if (!body) return null;
  const spaceAt = body.search(/\s/);
  const rawName = spaceAt === -1 ? body : body.slice(0, spaceAt);
  // Nama perintah hanya huruf, angka, dan tanda hubung.
  if (!/^[a-zA-Z0-9-]+$/.test(rawName)) return null;
  const argsText = spaceAt === -1 ? '' : body.slice(spaceAt).trim();
  return {
    name: rawName.toLowerCase(),
    args: splitArgs(argsText),
    argsText,
    mentions: extractMentions(trimmed),
  };
}

/** Pisah argumen per spasi; teks di dalam "kutip ganda" tetap satu argumen. */
export function splitArgs(text) {
  const args = [];
  if (!text) return args;
  const re = /"([^"]*)"|(\S+)/g;
  let m;
  while ((m = re.exec(text)) !== null) {
    args.push(m[1] !== undefined ? m[1] : m[2]);
  }
  return args;
}

/**
 * Tentukan JID target perintah moderasi dari, berurutan:
 * mention pertama, argumen nomor pertama, lalu pengirim pesan yang dikutip.
 */
export function resolveTargetJid({ mentions = [], args = [], quotedParticipant = null } = {}) {
  for (const mention of mentions) {
    const jid = phoneToJid(mention);
    if (jid) return jid;
  }
  for (const arg of args) {
    const phone = normalizePhone(arg);
    if (phone) return phoneToJid(phone);
  }
  if (quotedParticipant) {
    const phone = normalizePhone(quotedParticipant);
    if (phone) return phoneToJid(phone);
  }
  return null;
}
