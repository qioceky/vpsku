import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  BACKUP_MAGIC,
  collectBackupFiles,
  decryptBackup,
  encryptBackup,
  restoreBackupFiles,
} from '../../app/src/main/assets/bot/lib/backup.js';

const FILES = {
  'db.json': Buffer.from('{"owner":"6281234567890"}'),
  'auth_info/creds.json': Buffer.from('{"registered":true}'),
  'auth_info/session-1.json': Buffer.from([0, 1, 2, 250, 251]),
};

test('backup: round-trip enkripsi-dekripsi utuh', () => {
  const content = encryptBackup(FILES, 'kata-sandi-rahasia');
  const header = JSON.parse(content);
  assert.equal(header.magic, BACKUP_MAGIC);
  assert.equal(Buffer.from(header.salt, 'base64').length, 16);
  // Isi asli tidak terbaca di berkas.
  assert.ok(!content.includes('6281234567890'));

  const decrypted = decryptBackup(content, 'kata-sandi-rahasia');
  assert.deepEqual(decrypted.files['db.json'], FILES['db.json']);
  assert.deepEqual(decrypted.files['auth_info/creds.json'], FILES['auth_info/creds.json']);
  assert.deepEqual(decrypted.files['auth_info/session-1.json'], FILES['auth_info/session-1.json']);
  assert.ok(decrypted.createdAt);
});

test('backup: kata sandi salah ditolak', () => {
  const content = encryptBackup(FILES, 'kata-sandi-benar');
  assert.throws(() => decryptBackup(content, 'kata-sandi-salah'), /Kata sandi salah/);
});

test('backup: format bukan backup dan sandi pendek ditolak', () => {
  assert.throws(() => decryptBackup('{"magic":"LAIN"}', 'kata-sandi-panjang'), /bukan backup/);
  assert.throws(() => decryptBackup('bukan json', 'kata-sandi-panjang'), /tidak terbaca/);
  assert.throws(() => encryptBackup(FILES, 'pendek'), /minimal 8/);
});

test('backup: kumpulkan dari folder lalu restore ke folder lain', (t) => {
  const src = fs.mkdtempSync(path.join(os.tmpdir(), 'vpsku-backup-src-'));
  const dst = fs.mkdtempSync(path.join(os.tmpdir(), 'vpsku-backup-dst-'));
  t.after(() => {
    fs.rmSync(src, { recursive: true, force: true });
    fs.rmSync(dst, { recursive: true, force: true });
  });
  fs.mkdirSync(path.join(src, 'auth_info'));
  fs.writeFileSync(path.join(src, 'db.json'), '{"owner":null}');
  fs.writeFileSync(path.join(src, 'auth_info', 'creds.json'), '{"registered":true}');
  fs.writeFileSync(path.join(src, 'backup-lama.vpskubak'), 'jangan ikut');

  const files = collectBackupFiles(src);
  assert.deepEqual(Object.keys(files).sort(), ['auth_info/creds.json', 'db.json']);

  const decrypted = decryptBackup(encryptBackup(files, 'sandi-backup-123'), 'sandi-backup-123');
  const written = restoreBackupFiles(decrypted, dst);
  assert.deepEqual(written.sort(), ['auth_info/creds.json', 'db.json']);
  assert.equal(fs.readFileSync(path.join(dst, 'db.json'), 'utf8'), '{"owner":null}');
  assert.equal(
    fs.readFileSync(path.join(dst, 'auth_info', 'creds.json'), 'utf8'),
    '{"registered":true}',
  );
});

test('backup: restore menolak path di luar auth_info dan db.json', (t) => {
  const dst = fs.mkdtempSync(path.join(os.tmpdir(), 'vpsku-backup-jahat-'));
  t.after(() => fs.rmSync(dst, { recursive: true, force: true }));
  assert.throws(
    () => restoreBackupFiles({ files: { '../keluar.txt': Buffer.from('x') } }, dst),
    /tidak diizinkan/,
  );
  assert.throws(
    () => restoreBackupFiles({ files: { 'lain.txt': Buffer.from('x') } }, dst),
    /tidak diizinkan/,
  );
});
