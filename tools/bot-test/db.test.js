import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  clear401,
  defaultDb,
  loadDb,
  loadDbWithInfo,
  pairingCooldown,
  record401,
  saveDb,
} from '../../app/src/main/assets/bot/lib/db.js';

function tmpDbPath(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'vpsku-bot-test-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return path.join(dir, 'db.json');
}

test('db: simpan lalu muat kembali, .bak berisi versi sebelumnya', (t) => {
  const file = tmpDbPath(t);
  const db = defaultDb();
  db.owner = '6281234567890';
  saveDb(file, db);
  assert.equal(loadDb(file).owner, '6281234567890');

  db.owner = '6289999999999';
  saveDb(file, db);
  assert.equal(loadDb(file).owner, '6289999999999');
  const bak = JSON.parse(fs.readFileSync(`${file}.bak`, 'utf8'));
  assert.equal(bak.owner, '6281234567890');
  // Tidak ada berkas sementara tertinggal.
  assert.deepEqual(
    fs.readdirSync(path.dirname(file)).filter((n) => n.includes('.tmp-')),
    [],
  );
});

test('db: berkas utama rusak jatuh ke .bak', (t) => {
  const file = tmpDbPath(t);
  const db = defaultDb();
  db.owner = '6281234567890';
  saveDb(file, db);
  db.replies = { halo: 'hai' };
  saveDb(file, db); // .bak kini berisi versi owner saja

  fs.writeFileSync(file, '{rusak total');
  const { db: loaded, source } = loadDbWithInfo(file);
  assert.equal(source, 'bak');
  assert.equal(loaded.owner, '6281234567890');
});

test('db: belum ada berkas menghasilkan data bawaan lengkap', (t) => {
  const file = tmpDbPath(t);
  const { db, source } = loadDbWithInfo(file);
  assert.equal(source, 'new');
  assert.equal(db.owner, null);
  assert.deepEqual(db.reminders, []);
  assert.equal(db.meta.pairing.consecutive401, 0);
});

test('db: cooldown pairing setelah 401 beruntun', () => {
  const db = defaultDb();
  const now = 1_000_000;
  record401(db, now);
  assert.equal(pairingCooldown(db, now).active, false); // pertama masih wajar
  record401(db, now);
  const cooldown = pairingCooldown(db, now + 1000);
  assert.equal(cooldown.active, true);
  assert.ok(cooldown.remainingMs > 0 && cooldown.remainingMs <= 60_000);
  assert.equal(pairingCooldown(db, now + 61_000).active, false);
  clear401(db);
  assert.equal(db.meta.pairing.consecutive401, 0);
});
