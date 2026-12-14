import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  addReminder,
  parseReminderArgs,
  peekDueReminders,
  takeDueReminders,
} from '../../app/src/main/assets/bot/lib/pengingat.js';
import {
  BroadcastConfirmation,
  broadcastDelayMs,
} from '../../app/src/main/assets/bot/lib/broadcast.js';
import { defaultDb } from '../../app/src/main/assets/bot/lib/db.js';
import {
  formatDuration,
  maskPhone,
  normalizePhone,
  sanitizeLogText,
} from '../../app/src/main/assets/bot/lib/util.js';

test('pengingat: urai argumen valid dan tidak valid', () => {
  assert.deepEqual(parseReminderArgs(['30', 'minum', 'obat']), {
    minutes: 30,
    text: 'minum obat',
  });
  assert.equal(parseReminderArgs(['0', 'teks']), null);
  assert.equal(parseReminderArgs(['-5', 'teks']), null);
  assert.equal(parseReminderArgs(['abc', 'teks']), null);
  assert.equal(parseReminderArgs(['30']), null);
  assert.equal(parseReminderArgs(['999999', 'teks']), null);
});

test('pengingat: jatuh tempo diambil sekali, yang belum tetap tersimpan', () => {
  const db = defaultDb();
  const now = 1_000_000;
  addReminder(db, { chatJid: 'a@g.us', userJid: 'u@s.whatsapp.net', text: 'satu', minutes: 1, now });
  addReminder(db, { chatJid: 'a@g.us', userJid: 'u@s.whatsapp.net', text: 'dua', minutes: 60, now });

  assert.equal(peekDueReminders(db, now + 30_000).length, 0);
  const due = takeDueReminders(db, now + 61_000);
  assert.equal(due.length, 1);
  assert.equal(due[0].text, 'satu');
  assert.equal(db.reminders.length, 1);
  assert.equal(takeDueReminders(db, now + 62_000).length, 0);
});

test('broadcast: konfirmasi kode benar sekali pakai', () => {
  const bc = new BroadcastConfirmation();
  const now = 1_000_000;
  const req = bc.request({
    ownerJid: 'owner@s.whatsapp.net',
    text: 'Pengumuman penting',
    groupCount: 5,
    now,
    codeOverride: '1234',
  });
  assert.equal(req.ok, true);
  assert.equal(req.groupLimit, 5);
  assert.equal(bc.confirm({ ownerJid: 'owner@s.whatsapp.net', code: '9999', now }).ok, false);
  const ok = bc.confirm({ ownerJid: 'owner@s.whatsapp.net', code: '1234', now: now + 1000 });
  assert.equal(ok.ok, true);
  assert.equal(ok.text, 'Pengumuman penting');
  // Sekali pakai: konfirmasi ulang tidak ada pending.
  assert.equal(
    bc.confirm({ ownerJid: 'owner@s.whatsapp.net', code: '1234', now }).reason,
    'tidak-ada-pending',
  );
});

test('broadcast: kode kedaluwarsa setelah 60 detik ditolak', () => {
  const bc = new BroadcastConfirmation();
  const now = 1_000_000;
  bc.request({
    ownerJid: 'owner@s.whatsapp.net',
    text: 'Halo',
    groupCount: 3,
    now,
    codeOverride: '4321',
  });
  const result = bc.confirm({
    ownerJid: 'owner@s.whatsapp.net',
    code: '4321',
    now: now + 60_001,
  });
  assert.equal(result.ok, false);
  assert.equal(result.reason, 'kedaluwarsa');
});

test('broadcast: batas maksimal 20 grup dan jeda 3-6 detik', () => {
  const bc = new BroadcastConfirmation();
  const req = bc.request({
    ownerJid: 'owner@s.whatsapp.net',
    text: 'Halo',
    groupCount: 57,
    codeOverride: '0001',
  });
  assert.equal(req.groupLimit, 20);
  assert.equal(req.truncated, true);
  assert.equal(broadcastDelayMs(() => 0), 3000);
  assert.ok(broadcastDelayMs(() => 0.999) <= 6000);
  assert.equal(
    bc.request({ ownerJid: 'o@s.whatsapp.net', text: 'x', groupCount: 0 }).reason,
    'tidak-ada-grup',
  );
});

test('util: nomor dinormalisasi dan disamarkan di log', () => {
  assert.equal(normalizePhone('0812-3456-7890'), '6281234567890');
  assert.equal(normalizePhone('+62 812 3456 7890'), '6281234567890');
  assert.equal(normalizePhone('6281234567890:3@s.whatsapp.net'), '6281234567890');
  assert.equal(normalizePhone('bukan nomor'), null);

  const masked = maskPhone('6281234567890');
  assert.equal(masked, '6281****90');
  assert.ok(!masked.includes('2345678'));

  const logLine = sanitizeLogText('terhubung sebagai 6281234567890 di grup 120207123456789@g.us');
  assert.ok(!logLine.includes('6281234567890'));
  assert.ok(logLine.includes('6281****90'));
});

test('util: format durasi Bahasa Indonesia', () => {
  assert.equal(formatDuration(45_000), '45 detik');
  assert.equal(formatDuration(125_000), '2 menit 5 detik');
  assert.equal(formatDuration(3_660_000), '1 jam 1 menit');
});
