import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  FloodTracker,
  addWarn,
  containsLink,
  evaluateAntilink,
  getWarn,
  listWarns,
  registerLinkViolation,
  resetLinkViolations,
  resetWarn,
} from '../../app/src/main/assets/bot/lib/moderasi.js';
import { defaultGroup } from '../../app/src/main/assets/bot/lib/db.js';

test('warn: naik, terdaftar, lalu reset', () => {
  const group = defaultGroup();
  assert.equal(addWarn(group, 'a@s.whatsapp.net'), 1);
  assert.equal(addWarn(group, 'a@s.whatsapp.net'), 2);
  assert.equal(addWarn(group, 'b@s.whatsapp.net'), 1);
  assert.equal(getWarn(group, 'a@s.whatsapp.net'), 2);
  assert.deepEqual(listWarns(group), [
    { userJid: 'a@s.whatsapp.net', count: 2 },
    { userJid: 'b@s.whatsapp.net', count: 1 },
  ]);
  assert.equal(resetWarn(group, 'a@s.whatsapp.net'), 2);
  assert.equal(getWarn(group, 'a@s.whatsapp.net'), 0);
});

test('antiflood: pesan ke-9 dalam 10 detik dianggap banjir', () => {
  const tracker = new FloodTracker({ limit: 8, windowMs: 10_000 });
  const t0 = 1_000_000;
  for (let i = 0; i < 8; i += 1) {
    assert.equal(tracker.record('grup|user', t0 + i * 100).flooded, false);
  }
  assert.equal(tracker.record('grup|user', t0 + 900).flooded, true);
});

test('antiflood: jendela waktu bergeser, pesan lama tidak dihitung', () => {
  const tracker = new FloodTracker({ limit: 8, windowMs: 10_000 });
  const t0 = 1_000_000;
  for (let i = 0; i < 8; i += 1) tracker.record('k', t0 + i * 100);
  // 11 detik kemudian jendela lama sudah lewat.
  const result = tracker.record('k', t0 + 11_000);
  assert.equal(result.flooded, false);
  assert.equal(result.count, 1);
  // Pengirim lain tidak ikut terpengaruh.
  assert.equal(tracker.record('lain', t0).count, 1);
});

test('antilink: deteksi tautan berbagai bentuk', () => {
  assert.equal(containsLink('cek https://contoh.com/promo'), true);
  assert.equal(containsLink('cek www.contoh.com'), true);
  assert.equal(containsLink('gabung chat.whatsapp.com/AbCdEf'), true);
  assert.equal(containsLink('klik contoh.xyz sekarang'), true);
  assert.equal(containsLink('halo semua, apa kabar?'), false);
  assert.equal(containsLink('harga 3.5 ribu saja'), false);
});

test('antilink: admin dan owner bebas, anggota biasa dihapus', () => {
  const text = 'promo https://contoh.com';
  assert.equal(evaluateAntilink({ text, enabled: true }).action, 'delete');
  assert.equal(evaluateAntilink({ text, enabled: true, isAdmin: true }).action, 'allow');
  assert.equal(evaluateAntilink({ text, enabled: true, isOwner: true }).action, 'allow');
  assert.equal(evaluateAntilink({ text, enabled: false }).action, 'allow');
  assert.equal(evaluateAntilink({ text: 'tanpa tautan', enabled: true }).action, 'allow');
});

test('antilink: pelanggaran naik sampai 3 lalu bisa direset', () => {
  const group = defaultGroup();
  assert.equal(registerLinkViolation(group, 'u@s.whatsapp.net'), 1);
  assert.equal(registerLinkViolation(group, 'u@s.whatsapp.net'), 2);
  assert.equal(registerLinkViolation(group, 'u@s.whatsapp.net'), 3);
  resetLinkViolations(group, 'u@s.whatsapp.net');
  assert.equal(registerLinkViolation(group, 'u@s.whatsapp.net'), 1);
});
