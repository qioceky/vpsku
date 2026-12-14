// Backup sesi terenkripsi: AES-256-GCM, kunci dari PBKDF2-HMAC-SHA256.
// Format berkas JSON: { magic, salt, iv, tag, data } (semua base64 kecuali magic).
// Isi terenkripsi adalah JSON { createdAt, files: { "path": "base64 isi" } }.
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

export const BACKUP_MAGIC = 'VPSKUBAK1';
export const PBKDF2_ITERATIONS = 210_000;
const SALT_BYTES = 16;
const IV_BYTES = 12;

function deriveKey(password, salt) {
  return crypto.pbkdf2Sync(password, salt, PBKDF2_ITERATIONS, 32, 'sha256');
}

function requirePassword(password) {
  if (!password || typeof password !== 'string' || password.length < 8) {
    throw new Error('Kata sandi backup wajib diisi dan minimal 8 karakter.');
  }
}

/**
 * Enkripsi peta path -> Buffer menjadi teks berkas .vpskubak.
 * files: { "db.json": Buffer, "auth_info/creds.json": Buffer, ... }
 */
export function encryptBackup(files, password, now = new Date()) {
  requirePassword(password);
  const plain = {
    createdAt: now.toISOString(),
    files: Object.fromEntries(
      Object.entries(files).map(([p, buf]) => [p, Buffer.from(buf).toString('base64')]),
    ),
  };
  const salt = crypto.randomBytes(SALT_BYTES);
  const iv = crypto.randomBytes(IV_BYTES);
  const cipher = crypto.createCipheriv('aes-256-gcm', deriveKey(password, salt), iv);
  const data = Buffer.concat([
    cipher.update(JSON.stringify(plain), 'utf8'),
    cipher.final(),
  ]);
  return JSON.stringify(
    {
      magic: BACKUP_MAGIC,
      salt: salt.toString('base64'),
      iv: iv.toString('base64'),
      tag: cipher.getAuthTag().toString('base64'),
      data: data.toString('base64'),
    },
    null,
    2,
  );
}

/**
 * Dekripsi teks berkas .vpskubak. Melempar error bila format salah
 * atau kata sandi tidak cocok (tag GCM tidak valid).
 * Hasil: { createdAt, files: { path: Buffer } }
 */
export function decryptBackup(content, password) {
  requirePassword(password);
  let header;
  try {
    header = JSON.parse(String(content));
  } catch {
    throw new Error('Berkas backup tidak terbaca (bukan JSON yang valid).');
  }
  if (!header || header.magic !== BACKUP_MAGIC) {
    throw new Error('Berkas ini bukan backup VPSKu (magic tidak cocok).');
  }
  const salt = Buffer.from(header.salt || '', 'base64');
  const iv = Buffer.from(header.iv || '', 'base64');
  const tag = Buffer.from(header.tag || '', 'base64');
  const data = Buffer.from(header.data || '', 'base64');
  if (salt.length !== SALT_BYTES || iv.length !== IV_BYTES || tag.length === 0) {
    throw new Error('Kepala berkas backup rusak.');
  }
  const decipher = crypto.createDecipheriv('aes-256-gcm', deriveKey(password, salt), iv);
  decipher.setAuthTag(tag);
  let plainText;
  try {
    plainText = Buffer.concat([decipher.update(data), decipher.final()]).toString('utf8');
  } catch {
    throw new Error('Kata sandi salah atau berkas backup rusak.');
  }
  const plain = JSON.parse(plainText);
  const files = {};
  for (const [p, b64] of Object.entries(plain.files || {})) {
    files[p] = Buffer.from(b64, 'base64');
  }
  return { createdAt: plain.createdAt || null, files };
}

/** Kumpulkan isi auth_info/ dan db.json dari folder bot menjadi peta path->Buffer. */
export function collectBackupFiles(homeDir) {
  const files = {};
  const dbFile = path.join(homeDir, 'db.json');
  if (fs.existsSync(dbFile)) files['db.json'] = fs.readFileSync(dbFile);
  const authDir = path.join(homeDir, 'auth_info');
  if (fs.existsSync(authDir)) {
    const walk = (dir, rel) => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        const abs = path.join(dir, entry.name);
        const relPath = rel ? `${rel}/${entry.name}` : entry.name;
        if (entry.isDirectory()) walk(abs, relPath);
        else if (entry.isFile()) files[`auth_info/${relPath}`] = fs.readFileSync(abs);
      }
    };
    walk(authDir, '');
  }
  return files;
}

const ALLOWED_RESTORE = /^(db\.json|auth_info\/[A-Za-z0-9._\-/]+)$/;

/**
 * Tulis hasil dekripsi ke folder tujuan. Hanya db.json dan auth_info/** yang
 * diterima; path lain (termasuk "..") ditolak. Hasil: daftar path tertulis.
 */
export function restoreBackupFiles(decrypted, destDir) {
  const written = [];
  for (const [rel, buf] of Object.entries(decrypted.files)) {
    const clean = rel.replace(/\\/g, '/');
    if (!ALLOWED_RESTORE.test(clean) || clean.split('/').includes('..')) {
      throw new Error(`Path backup tidak diizinkan: ${rel}`);
    }
    const abs = path.join(destDir, clean);
    fs.mkdirSync(path.dirname(abs), { recursive: true });
    fs.writeFileSync(abs, buf);
    written.push(clean);
  }
  return written;
}
