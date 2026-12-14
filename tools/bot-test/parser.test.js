import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  extractMentions,
  parseCommand,
  resolveTargetJid,
  splitArgs,
} from '../../app/src/main/assets/bot/lib/parser.js';

test('parser: perintah sederhana dengan prefix titik', () => {
  const cmd = parseCommand('.ping');
  assert.equal(cmd.name, 'ping');
  assert.deepEqual(cmd.args, []);
  assert.equal(cmd.argsText, '');
});

test('parser: nama perintah huruf kecil, argumen dan argsText utuh', () => {
  const cmd = parseCommand('.Ingatkan 30 minum obat');
  assert.equal(cmd.name, 'ingatkan');
  assert.deepEqual(cmd.args, ['30', 'minum', 'obat']);
  assert.equal(cmd.argsText, '30 minum obat');
});

test('parser: bukan perintah mengembalikan null', () => {
  assert.equal(parseCommand('halo semua'), null);
  assert.equal(parseCommand('.'), null);
  assert.equal(parseCommand(''), null);
  assert.equal(parseCommand(null), null);
  assert.equal(parseCommand('.!!!'), null);
});

test('parser: argumen berkutip tetap satu', () => {
  assert.deepEqual(splitArgs('"dua kata" tiga'), ['dua kata', 'tiga']);
  const cmd = parseCommand('.catat "belanja besok" pagi');
  assert.deepEqual(cmd.args, ['belanja besok', 'pagi']);
});

test('parser: mention diekstrak dan dinormalisasi', () => {
  assert.deepEqual(extractMentions('hai @6281234567890 dan @0812-3456-7891'), [
    '6281234567890',
    '6281234567891',
  ]);
  const cmd = parseCommand('.warn @6281234567890 jangan spam');
  assert.deepEqual(cmd.mentions, ['6281234567890']);
});

test('parser: target dari mention, argumen nomor, lalu kutipan', () => {
  assert.equal(
    resolveTargetJid({ mentions: ['6281234567890'], args: ['6289999999999'] }),
    '6281234567890@s.whatsapp.net',
  );
  assert.equal(
    resolveTargetJid({ args: ['081234567890'] }),
    '6281234567890@s.whatsapp.net',
  );
  assert.equal(
    resolveTargetJid({ quotedParticipant: '6281234567890@s.whatsapp.net' }),
    '6281234567890@s.whatsapp.net',
  );
  assert.equal(resolveTargetJid({ args: ['bukan-nomor'] }), null);
});
