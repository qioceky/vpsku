#!/usr/bin/env node
// VPSKu Bot — bot WhatsApp clean-room untuk project VPSKu.
// Berjalan di atas Baileys 6.7.24 dengan pairing kode 8 digit.
// Semua teks di berkas ini tulisan sendiri dalam Bahasa Indonesia.
//
// Variabel lingkungan:
//   VPSKU_BOT_PHONE       nomor bot format 62xxx untuk pairing pertama
//   VPSKU_BOT_HOME        folder data (auth_info/ + db.json), bawaan: cwd
//   VPSKU_BACKUP_PASSWORD kata sandi backup terenkripsi (perintah .backup)
//
// Mode khusus: node bot.js --restore <berkas.vpskubak>
//   Memulihkan backup ke VPSKU_BOT_HOME memakai VPSKU_BACKUP_PASSWORD.
//   Jalankan hanya saat bot berhenti.

import fs from 'node:fs';
import path from 'node:path';
import process from 'node:process';
import makeWASocket, {
  DisconnectReason,
  fetchLatestBaileysVersion,
  jidNormalizedUser,
  useMultiFileAuthState,
} from '@whiskeysockets/baileys';
import pino from 'pino';

import {
  clear401,
  getGroup,
  loadDbWithInfo,
  pairingCooldown,
  record401,
  saveDb,
} from './lib/db.js';
import { parseCommand, resolveTargetJid } from './lib/parser.js';
import {
  FloodTracker,
  WARN_LIMIT,
  addWarn,
  evaluateAntilink,
  getWarn,
  listWarns,
  registerLinkViolation,
  resetLinkViolations,
  resetWarn,
  welcomeText,
} from './lib/moderasi.js';
import {
  collectBackupFiles,
  decryptBackup,
  encryptBackup,
  restoreBackupFiles,
} from './lib/backup.js';
import { addReminder, parseReminderArgs, takeDueReminders } from './lib/pengingat.js';
import {
  BroadcastConfirmation,
  broadcastDelayMs,
} from './lib/broadcast.js';
import {
  fileStamp,
  formatDuration,
  jidToPhone,
  maskPhone,
  normalizePhone,
  phoneToJid,
  sanitizeLogText,
  sleep,
} from './lib/util.js';

const BOT_NAME = 'VPSKu Bot';
const BOT_VERSION = '0.1.0';
const MAX_PAIRING_REQUESTS = 3;
const RECONNECT_MAX_MS = 30_000;

const HOME = path.resolve(process.env.VPSKU_BOT_HOME || process.cwd());
const AUTH_DIR = path.join(HOME, 'auth_info');
const DB_PATH = path.join(HOME, 'db.json');
const PAIRING_PHONE = normalizePhone(process.env.VPSKU_BOT_PHONE || '');

fs.mkdirSync(HOME, { recursive: true });

// Log tersamar: nomor telepon tidak pernah dicetak utuh, isi pesan
// pribadi tidak pernah dicetak.
function log(level, message) {
  const stamp = new Date().toISOString();
  console.log(`[${stamp}] [${level}] ${sanitizeLogText(message)}`);
}
const info = (m) => log('INFO', m);
const warnLog = (m) => log('PERINGATAN', m);
const errorLog = (m) => log('ERROR', m);

const { db, source: dbSource } = loadDbWithInfo(DB_PATH);
if (dbSource === 'bak') warnLog('db.json rusak, memakai cadangan db.json.bak.');
else if (dbSource === 'new') info('Basis data baru dibuat.');

function persist() {
  try {
    saveDb(DB_PATH, db);
  } catch (err) {
    // Error simpan dicatat, tidak ditelan.
    errorLog(`Gagal menyimpan db.json: ${err.message}`);
  }
}

// --- Mode restore manual (bot harus berhenti) ---
if (process.argv[2] === '--restore') {
  const file = process.argv[3];
  const password = process.env.VPSKU_BACKUP_PASSWORD || '';
  if (!file) {
    errorLog('Pakai: node bot.js --restore <berkas.vpskubak>');
    process.exit(2);
  }
  if (!password) {
    errorLog('VPSKU_BACKUP_PASSWORD belum diisi; restore dibatalkan.');
    process.exit(2);
  }
  try {
    const decrypted = decryptBackup(fs.readFileSync(file, 'utf8'), password);
    const written = restoreBackupFiles(decrypted, HOME);
    info(`Restore selesai, ${written.length} berkas ditulis ke folder bot.`);
    process.exit(0);
  } catch (err) {
    errorLog(`Restore gagal: ${err.message}`);
    process.exit(1);
  }
}

const startedAt = Date.now();
let connectedAt = null;
let sock = null;
let reconnectAttempt = 0;
let reconnectTimer = null;
let pairingRequests = 0;
let stopping = false;

const floodTracker = new FloodTracker({ limit: 8, windowMs: 10_000 });
const broadcastConfirm = new BroadcastConfirmation();
const groupMetaCache = new Map(); // jid -> { at, meta }

function scheduleReconnect(delayMs, reason) {
  if (stopping || reconnectTimer) return;
  info(`Sambung ulang dalam ${Math.round(delayMs / 1000)} detik (${reason}).`);
  reconnectTimer = setTimeout(() => {
    reconnectTimer = null;
    connect().catch((err) => {
      errorLog(`Gagal menyambung: ${err.message}`);
      scheduleReconnect(nextBackoff(), 'galat sambung');
    });
  }, delayMs);
}

function nextBackoff() {
  reconnectAttempt += 1;
  const base = Math.min(RECONNECT_MAX_MS, 2000 * 2 ** (reconnectAttempt - 1));
  return base + Math.floor(Math.random() * 1000);
}

async function resolveWaVersion() {
  try {
    const result = await Promise.race([
      fetchLatestBaileysVersion(),
      sleep(8000).then(() => { throw new Error('batas waktu ambil versi'); }),
    ]);
    if (Array.isArray(result?.version)) {
      db.meta.waVersion = result.version;
      persist();
      return result.version;
    }
    throw new Error('versi tidak dikenal');
  } catch (err) {
    if (Array.isArray(db.meta.waVersion)) {
      warnLog(`Gagal ambil versi WA Web terbaru (${err.message}); memakai versi terakhir yang bagus.`);
      return db.meta.waVersion;
    }
    warnLog(`Gagal ambil versi WA Web terbaru (${err.message}); memakai bawaan Baileys.`);
    return undefined;
  }
}

async function connect() {
  const { state, saveCreds } = await useMultiFileAuthState(AUTH_DIR);
  const registered = Boolean(state.creds?.registered);

  if (!registered && !PAIRING_PHONE) {
    console.log('Bot belum terdaftar dan VPSKU_BOT_PHONE kosong.');
    console.log('Isi VPSKU_BOT_PHONE dengan nomor WhatsApp bot format 62xxx,');
    console.log('lalu jalankan lagi. Kode pairing 8 digit akan dicetak di log.');
    process.exit(2);
  }

  if (!registered) {
    const cooldown = pairingCooldown(db);
    if (cooldown.active) {
      warnLog(
        `Pairing ditahan karena penolakan 401 beruntun. ` +
        `Sisa masa tunggu: ${formatDuration(cooldown.remainingMs)}.`,
      );
      scheduleReconnect(cooldown.remainingMs + 1000, 'menunggu cooldown pairing');
      return;
    }
  }

  const version = await resolveWaVersion();
  sock = makeWASocket({
    auth: state,
    ...(version ? { version } : {}),
    logger: pino({ level: 'silent' }),
    printQRInTerminal: false,
    browser: [BOT_NAME, 'Chrome', BOT_VERSION],
    markOnlineOnConnect: false,
  });

  sock.ev.on('creds.update', saveCreds);
  sock.ev.on('connection.update', (update) => {
    handleConnectionUpdate(update).catch((err) =>
      errorLog(`Galat status koneksi: ${err.message}`),
    );
  });
  sock.ev.on('messages.upsert', ({ messages, type }) => {
    if (type !== 'notify') return;
    for (const msg of messages) {
      handleMessage(msg).catch((err) => errorLog(`Galat menangani pesan: ${err.message}`));
    }
  });
  sock.ev.on('group-participants.update', (event) => {
    handleParticipantsUpdate(event).catch((err) =>
      errorLog(`Galat sambutan anggota: ${err.message}`),
    );
  });

  if (!registered && PAIRING_PHONE) {
    // Beri jeda agar soket siap sebelum meminta kode pairing.
    setTimeout(() => {
      requestPairing().catch((err) => errorLog(`Galat pairing: ${err.message}`));
    }, 3000);
  }
}

async function requestPairing() {
  if (!sock || sock.authState?.creds?.registered) return;
  const cooldown = pairingCooldown(db);
  if (cooldown.active) {
    warnLog(`Pairing ditolak sementara. Sisa masa tunggu: ${formatDuration(cooldown.remainingMs)}.`);
    return;
  }
  if (pairingRequests >= MAX_PAIRING_REQUESTS) {
    errorLog(`Batas ${MAX_PAIRING_REQUESTS} permintaan kode pairing per proses tercapai. Mulai ulang bot untuk mencoba lagi.`);
    return;
  }
  pairingRequests += 1;
  info(`Meminta kode pairing untuk nomor ${maskPhone(PAIRING_PHONE)} (permintaan ke-${pairingRequests}).`);
  const code = await sock.requestPairingCode(PAIRING_PHONE);
  const pretty = code.length === 8 ? `${code.slice(0, 4)}-${code.slice(4)}` : code;
  // Awalan tetap agar aplikasi Android mudah menangkap kode dari log.
  console.log(`KODE PAIRING: ${pretty}`);
  info('Masukkan kode itu di WhatsApp: Perangkat tertaut > Tautkan dengan nomor telepon.');
}

async function handleConnectionUpdate(update) {
  const { connection, lastDisconnect } = update;
  if (connection === 'open') {
    reconnectAttempt = 0;
    connectedAt = Date.now();
    clear401(db);
    // Owner bawaan adalah nomor bot sendiri sampai diganti lewat .setowner.
    if (!db.owner) {
      const own = jidToPhone(sock?.user?.id) || PAIRING_PHONE;
      if (own) db.owner = own;
    }
    persist();
    info(`Terhubung sebagai ${maskPhone(jidToPhone(sock?.user?.id) || PAIRING_PHONE)}.`);
    return;
  }
  if (connection !== 'close') return;
  connectedAt = null;
  const statusCode = lastDisconnect?.error?.output?.statusCode;
  info(`Koneksi tertutup (kode ${statusCode ?? 'tidak dikenal'}).`);

  if (statusCode === DisconnectReason.loggedOut) {
    // 401: sesi dicabut/tidak berlaku. Catat untuk cooldown, hapus sesi,
    // lalu siap pairing ulang.
    const { consecutive401, cooldownMs } = record401(db);
    persist();
    fs.rmSync(AUTH_DIR, { recursive: true, force: true });
    warnLog(`Sesi keluar (401 ke-${consecutive401}); auth_info dihapus.`);
    if (cooldownMs > 0) {
      warnLog(`Pairing baru ditahan ${formatDuration(cooldownMs)} agar tidak memicu pembatasan.`);
      scheduleReconnect(cooldownMs + 1000, 'cooldown setelah 401');
    } else if (PAIRING_PHONE) {
      scheduleReconnect(3000, 'pairing ulang setelah keluar');
    } else {
      console.log('Sesi berakhir. Isi VPSKU_BOT_PHONE lalu jalankan lagi untuk pairing ulang.');
      process.exit(2);
    }
    return;
  }
  if (statusCode === DisconnectReason.restartRequired) {
    scheduleReconnect(1000, 'server meminta mulai ulang');
    return;
  }
  if (statusCode === DisconnectReason.connectionReplaced) {
    errorLog('Koneksi digantikan sesi lain; bot berhenti menyambung ulang.');
    return;
  }
  // badSession dan gangguan jaringan lain: coba lagi tanpa menghapus sesi.
  scheduleReconnect(nextBackoff(), `kode ${statusCode ?? 'jaringan'}`);
}

// --- Pembantu pesan ---

function extractText(msg) {
  const m = msg.message || {};
  return (
    m.conversation ||
    m.extendedTextMessage?.text ||
    m.imageMessage?.caption ||
    m.videoMessage?.caption ||
    ''
  );
}

function quotedParticipantOf(msg) {
  return msg.message?.extendedTextMessage?.contextInfo?.participant || null;
}

function mentionedJidsOf(msg) {
  return msg.message?.extendedTextMessage?.contextInfo?.mentionedJid || [];
}

async function reply(chatJid, text, mentions = []) {
  await sock.sendMessage(chatJid, {
    text,
    ...(mentions.length ? { mentions } : {}),
  });
}

async function groupMeta(groupJid) {
  const cached = groupMetaCache.get(groupJid);
  if (cached && Date.now() - cached.at < 60_000) return cached.meta;
  const meta = await sock.groupMetadata(groupJid);
  groupMetaCache.set(groupJid, { at: Date.now(), meta });
  return meta;
}

function isAdminIn(meta, jid) {
  if (!meta || !jid) return false;
  const target = jidNormalizedUser(jid);
  return meta.participants.some(
    (p) => jidNormalizedUser(p.id) === target && (p.admin === 'admin' || p.admin === 'superadmin'),
  );
}

function botJid() {
  return sock?.user?.id ? jidNormalizedUser(sock.user.id) : null;
}

async function tryDelete(chatJid, key) {
  try {
    await sock.sendMessage(chatJid, { delete: key });
    return true;
  } catch (err) {
    warnLog(`Gagal menghapus pesan di grup (bot mungkin bukan admin): ${err.message}`);
    return false;
  }
}

async function tryKick(groupJid, targetJid) {
  try {
    await sock.groupParticipantsUpdate(groupJid, [targetJid], 'remove');
    return true;
  } catch (err) {
    warnLog(`Gagal mengeluarkan anggota (bot mungkin bukan admin): ${err.message}`);
    return false;
  }
}

async function handleParticipantsUpdate({ id: groupJid, participants, action }) {
  groupMetaCache.delete(groupJid); // keanggotaan berubah, metadata lama basi
  if (action !== 'add') return;
  const group = getGroup(db, groupJid);
  if (!group.welcome) return;
  let subject = 'grup ini';
  try {
    subject = (await groupMeta(groupJid)).subject || subject;
  } catch { /* nama grup tidak wajib */ }
  const phones = participants.map((p) => jidToPhone(p)).filter(Boolean);
  if (!phones.length) return;
  await reply(groupJid, welcomeText(subject, phones), participants);
}

async function handleMessage(msg) {
  if (!msg.message || !msg.key?.remoteJid) return;
  const chatJid = msg.key.remoteJid;
  if (chatJid === 'status@broadcast') return;
  const isGroup = chatJid.endsWith('@g.us');
  const fromMe = Boolean(msg.key.fromMe);
  const senderJid = fromMe
    ? botJid()
    : jidNormalizedUser(msg.key.participant || chatJid);
  const senderPhone = jidToPhone(senderJid);
  const text = extractText(msg).trim();
  if (!text) return;

  const isOwner = Boolean(db.owner && senderPhone === db.owner);
  let meta = null;
  let senderIsAdmin = false;
  let botIsAdmin = false;
  if (isGroup) {
    try {
      meta = await groupMeta(chatJid);
      senderIsAdmin = isAdminIn(meta, senderJid);
      botIsAdmin = isAdminIn(meta, botJid());
    } catch (err) {
      warnLog(`Gagal membaca metadata grup: ${err.message}`);
    }
  }
  const exempt = isOwner || senderIsAdmin || fromMe;

  // --- Moderasi grup (owner & admin bebas) ---
  if (isGroup && !exempt) {
    const group = getGroup(db, chatJid);
    if (group.antiflood) {
      const { flooded } = floodTracker.record(`${chatJid}|${senderJid}`);
      if (flooded) {
        await tryDelete(chatJid, msg.key);
        await reply(
          chatJid,
          `@${senderPhone}, pelan-pelan ya. Pesan terlalu cepat dianggap banjir (flood) dan dihapus.`,
          [senderJid],
        );
        return;
      }
    }
    const verdict = evaluateAntilink({
      text,
      enabled: group.antilink,
      isAdmin: senderIsAdmin,
      isOwner,
    });
    if (verdict.action === 'delete') {
      const count = registerLinkViolation(group, senderJid);
      persist();
      await tryDelete(chatJid, msg.key);
      if (count >= 3) {
        resetLinkViolations(group, senderJid);
        persist();
        const kicked = botIsAdmin ? await tryKick(chatJid, senderJid) : false;
        await reply(
          chatJid,
          kicked
            ? `@${senderPhone} dikeluarkan karena mengirim tautan 3 kali.`
            : `@${senderPhone}, ini pelanggaran tautan ke-3. Bot belum admin, jadi belum bisa mengeluarkan.`,
          [senderJid],
        );
      } else {
        await reply(
          chatJid,
          `@${senderPhone}, tautan tidak diizinkan di grup ini. Pelanggaran ke-${count} dari 3.`,
          [senderJid],
        );
      }
      return;
    }
  }

  const cmd = parseCommand(text);
  if (!cmd) {
    // Balasan otomatis kata kunci persis (tidak untuk pesan sendiri).
    if (!fromMe) {
      const auto = db.replies[text.toLowerCase()];
      if (auto) await reply(chatJid, auto);
    }
    return;
  }

  const ctx = {
    msg, chatJid, isGroup, senderJid, senderPhone, isOwner,
    senderIsAdmin, botIsAdmin, meta, cmd, text,
  };
  await runCommand(ctx);
}

// --- Perintah ---

const MENU_TEXT = [
  `*${BOT_NAME} v${BOT_VERSION}*`,
  'Awalan perintah: titik (.)',
  '',
  '*Umum*',
  '.menu — daftar perintah ini',
  '.ping — cek bot merespons',
  '.info — info bot',
  '.runtime — lama bot berjalan',
  '.owner — tampilkan owner',
  '.grupinfo — info grup ini',
  '',
  '*Pengingat & catatan*',
  '.ingatkan <menit> <teks> — ingatkan saya nanti',
  '.catat <teks> — simpan catatan di chat ini',
  '.catatan — lihat catatan',
  '.hapuscatatan <nomor> — hapus catatan',
  '',
  '*Balasan otomatis*',
  '.addreply <kata kunci> | <balasan>',
  '.delreply <kata kunci>',
  '.listreply — daftar kata kunci',
  '',
  '*Moderasi grup (admin)*',
  '.antilink on/off — larang tautan dari anggota',
  '.antiflood on/off — batasi pesan terlalu cepat',
  '.welcome on/off — sambut anggota baru',
  '.warn @anggota — beri peringatan (3x dikeluarkan)',
  '.listwarn — daftar peringatan',
  '.delwarn @anggota — hapus peringatan',
  '.kick @anggota — keluarkan anggota',
  '.promote @anggota — jadikan admin',
  '.demote @anggota — turunkan admin',
  '.tagall <teks> — sebut semua anggota',
  '',
  '*Khusus owner*',
  '.setowner <nomor/@mention> — ganti owner',
  '.broadcast <teks> — kirim ke semua grup (pakai konfirmasi)',
  '.backup — buat backup sesi terenkripsi',
  '.restore-info — cara memulihkan backup',
].join('\n');

async function runCommand(ctx) {
  const { chatJid, isGroup, cmd } = ctx;
  const group = isGroup ? getGroup(db, chatJid) : null;

  const needGroup = async () => {
    if (isGroup) return true;
    await reply(chatJid, 'Perintah ini hanya untuk di dalam grup.');
    return false;
  };
  const needAdmin = async () => {
    if (ctx.isOwner || ctx.senderIsAdmin) return true;
    await reply(chatJid, 'Perintah ini hanya untuk admin grup atau owner.');
    return false;
  };
  const needOwner = async () => {
    if (ctx.isOwner) return true;
    await reply(chatJid, 'Perintah ini hanya untuk owner bot.');
    return false;
  };
  const needBotAdmin = async () => {
    if (ctx.botIsAdmin) return true;
    await reply(chatJid, 'Bot harus jadi admin grup dulu untuk melakukan itu.');
    return false;
  };
  const target = () =>
    resolveTargetJid({
      mentions: [
        ...mentionedJidsOf(ctx.msg).map((j) => jidToPhone(j)).filter(Boolean),
        ...cmd.mentions,
      ],
      args: cmd.args,
      quotedParticipant: quotedParticipantOf(ctx.msg),
    });

  switch (cmd.name) {
    case 'menu':
      await reply(chatJid, MENU_TEXT);
      return;

    case 'ping': {
      const sentAt = Number(ctx.msg.messageTimestamp || 0) * 1000;
      const lag = sentAt ? Math.max(0, Date.now() - sentAt) : null;
      await reply(chatJid, lag === null ? 'Pong! Bot aktif.' : `Pong! Bot aktif, jeda pesan sekitar ${lag} ms.`);
      return;
    }

    case 'info':
      await reply(
        chatJid,
        [
          `*${BOT_NAME}* v${BOT_VERSION}`,
          `Nomor bot: ${maskPhone(jidToPhone(botJid()))}`,
          `Owner: ${db.owner ? maskPhone(db.owner) : 'belum terpasang'}`,
          `Grup terdaftar: ${Object.keys(db.groups).length}`,
          `Pengingat aktif: ${db.reminders.length}`,
          'Ketik .menu untuk daftar perintah.',
        ].join('\n'),
      );
      return;

    case 'runtime':
      await reply(
        chatJid,
        `Bot berjalan ${formatDuration(Date.now() - startedAt)}` +
          (connectedAt ? `, terhubung ${formatDuration(Date.now() - connectedAt)}.` : ', saat ini belum terhubung.'),
      );
      return;

    case 'owner': {
      if (!db.owner) {
        await reply(chatJid, 'Owner belum terpasang.');
        return;
      }
      await reply(chatJid, `Owner bot: @${db.owner}`, [phoneToJid(db.owner)]);
      return;
    }

    case 'setowner': {
      if (!(await needOwner())) return;
      const newOwner = target();
      const phone = jidToPhone(newOwner);
      if (!phone) {
        await reply(chatJid, 'Pakai: .setowner 62812xxxx atau .setowner @mention');
        return;
      }
      db.owner = phone;
      persist();
      await reply(chatJid, `Owner diganti ke @${phone}.`, [phoneToJid(phone)]);
      return;
    }

    case 'antilink':
    case 'antiflood':
    case 'welcome': {
      if (!(await needGroup()) || !(await needAdmin())) return;
      const value = (cmd.args[0] || '').toLowerCase();
      if (value !== 'on' && value !== 'off') {
        await reply(chatJid, `Status ${cmd.name}: ${group[cmd.name] ? 'on' : 'off'}. Pakai .${cmd.name} on atau .${cmd.name} off.`);
        return;
      }
      group[cmd.name] = value === 'on';
      persist();
      await reply(chatJid, `${cmd.name} sekarang ${value} untuk grup ini.`);
      return;
    }

    case 'warn': {
      if (!(await needGroup()) || !(await needAdmin())) return;
      const t = target();
      if (!t) {
        await reply(chatJid, 'Pakai: .warn @anggota');
        return;
      }
      const count = addWarn(group, t);
      persist();
      const phone = jidToPhone(t);
      if (count >= WARN_LIMIT) {
        resetWarn(group, t);
        persist();
        const kicked = ctx.botIsAdmin ? await tryKick(chatJid, t) : false;
        await reply(
          chatJid,
          kicked
            ? `@${phone} dikeluarkan setelah ${WARN_LIMIT} peringatan.`
            : `@${phone} sudah ${WARN_LIMIT} peringatan, tetapi bot belum admin jadi belum bisa mengeluarkan.`,
          [t],
        );
      } else {
        await reply(chatJid, `@${phone} kena peringatan ke-${count} dari ${WARN_LIMIT}.`, [t]);
      }
      return;
    }

    case 'listwarn': {
      if (!(await needGroup())) return;
      const rows = listWarns(group);
      if (!rows.length) {
        await reply(chatJid, 'Tidak ada peringatan aktif di grup ini.');
        return;
      }
      await reply(
        chatJid,
        ['*Peringatan aktif*', ...rows.map((r) => `- @${jidToPhone(r.userJid)}: ${r.count}x`)].join('\n'),
        rows.map((r) => r.userJid),
      );
      return;
    }

    case 'delwarn': {
      if (!(await needGroup()) || !(await needAdmin())) return;
      const t = target();
      if (!t) {
        await reply(chatJid, 'Pakai: .delwarn @anggota');
        return;
      }
      const had = resetWarn(group, t);
      persist();
      await reply(
        chatJid,
        had ? `Peringatan @${jidToPhone(t)} dihapus (sebelumnya ${had}x).` : `@${jidToPhone(t)} tidak punya peringatan.`,
        [t],
      );
      return;
    }

    case 'kick':
    case 'promote':
    case 'demote': {
      if (!(await needGroup()) || !(await needAdmin()) || !(await needBotAdmin())) return;
      const t = target();
      if (!t) {
        await reply(chatJid, `Pakai: .${cmd.name} @anggota`);
        return;
      }
      if (jidToPhone(t) === db.owner) {
        await reply(chatJid, 'Owner bot tidak bisa dikenai perintah itu.');
        return;
      }
      const action = cmd.name === 'kick' ? 'remove' : cmd.name;
      try {
        await sock.groupParticipantsUpdate(chatJid, [t], action);
        groupMetaCache.delete(chatJid);
        const verb = { kick: 'dikeluarkan', promote: 'dijadikan admin', demote: 'diturunkan dari admin' }[cmd.name];
        await reply(chatJid, `@${jidToPhone(t)} ${verb}.`, [t]);
      } catch (err) {
        warnLog(`Gagal ${cmd.name}: ${err.message}`);
        await reply(chatJid, `Gagal ${cmd.name}. Pastikan bot admin dan target masih anggota grup.`);
      }
      return;
    }

    case 'tagall': {
      if (!(await needGroup()) || !(await needAdmin())) return;
      const participants = (ctx.meta?.participants || []).map((p) => jidNormalizedUser(p.id));
      if (!participants.length) {
        await reply(chatJid, 'Daftar anggota grup belum terbaca, coba lagi sebentar.');
        return;
      }
      const note = cmd.argsText || 'Perhatian semuanya.';
      const mentionsText = participants.map((j) => `@${jidToPhone(j)}`).join(' ');
      await reply(chatJid, `${note}\n\n${mentionsText}`, participants);
      return;
    }

    case 'grupinfo': {
      if (!(await needGroup())) return;
      const meta = ctx.meta;
      const admins = (meta?.participants || []).filter((p) => p.admin).length;
      await reply(
        chatJid,
        [
          `*${meta?.subject || 'Grup'}*`,
          `Anggota: ${meta?.participants?.length ?? '?'} (admin: ${admins})`,
          `Antilink: ${group.antilink ? 'on' : 'off'}`,
          `Antiflood: ${group.antiflood ? 'on' : 'off'}`,
          `Welcome: ${group.welcome ? 'on' : 'off'}`,
          `Bot admin: ${ctx.botIsAdmin ? 'ya' : 'belum'}`,
        ].join('\n'),
      );
      return;
    }

    case 'addreply': {
      if (!(await needAdminOrOwnerPrivate(ctx))) return;
      const pipeAt = cmd.argsText.indexOf('|');
      let keyword;
      let answer;
      if (pipeAt >= 0) {
        keyword = cmd.argsText.slice(0, pipeAt).trim().toLowerCase();
        answer = cmd.argsText.slice(pipeAt + 1).trim();
      } else {
        keyword = (cmd.args[0] || '').toLowerCase();
        answer = cmd.args.slice(1).join(' ').trim();
      }
      if (!keyword || !answer) {
        await reply(chatJid, 'Pakai: .addreply <kata kunci> | <balasan>');
        return;
      }
      db.replies[keyword] = answer;
      persist();
      await reply(chatJid, `Balasan otomatis tersimpan. Kata kunci "${keyword}" akan dibalas persis seperti yang diatur.`);
      return;
    }

    case 'delreply': {
      if (!(await needAdminOrOwnerPrivate(ctx))) return;
      const keyword = cmd.argsText.trim().toLowerCase();
      if (!keyword || !(keyword in db.replies)) {
        await reply(chatJid, 'Kata kunci itu tidak ditemukan. Lihat .listreply.');
        return;
      }
      delete db.replies[keyword];
      persist();
      await reply(chatJid, `Balasan otomatis "${keyword}" dihapus.`);
      return;
    }

    case 'listreply': {
      const keys = Object.keys(db.replies).sort();
      await reply(
        chatJid,
        keys.length
          ? ['*Kata kunci balasan otomatis*', ...keys.map((k) => `- ${k}`)].join('\n')
          : 'Belum ada balasan otomatis. Tambah dengan .addreply.',
      );
      return;
    }

    case 'ingatkan': {
      const parsed = parseReminderArgs(cmd.args);
      if (!parsed) {
        await reply(chatJid, 'Pakai: .ingatkan <menit 1-10080> <teks>. Contoh: .ingatkan 30 minum obat');
        return;
      }
      addReminder(db, {
        chatJid,
        userJid: ctx.senderJid,
        text: parsed.text,
        minutes: parsed.minutes,
      });
      persist();
      await reply(chatJid, `Siap, saya ingatkan dalam ${parsed.minutes} menit: "${parsed.text}".`);
      return;
    }

    case 'catat': {
      const noteText = cmd.argsText.trim();
      if (!noteText) {
        await reply(chatJid, 'Pakai: .catat <teks catatan>');
        return;
      }
      if (!db.notes[chatJid]) db.notes[chatJid] = [];
      db.notes[chatJid].push({
        id: Date.now().toString(36),
        text: noteText,
        by: ctx.senderPhone,
        at: Date.now(),
      });
      persist();
      await reply(chatJid, `Catatan nomor ${db.notes[chatJid].length} tersimpan di chat ini.`);
      return;
    }

    case 'catatan': {
      const notes = db.notes[chatJid] || [];
      await reply(
        chatJid,
        notes.length
          ? ['*Catatan chat ini*', ...notes.map((n, i) => `${i + 1}. ${n.text}`)].join('\n')
          : 'Belum ada catatan di chat ini. Tambah dengan .catat <teks>.',
      );
      return;
    }

    case 'hapuscatatan': {
      const notes = db.notes[chatJid] || [];
      const index = Number(cmd.args[0]) - 1;
      if (!Number.isInteger(index) || index < 0 || index >= notes.length) {
        await reply(chatJid, 'Pakai: .hapuscatatan <nomor dari .catatan>');
        return;
      }
      const [removed] = notes.splice(index, 1);
      persist();
      await reply(chatJid, `Catatan dihapus: "${removed.text}".`);
      return;
    }

    case 'broadcast':
      await handleBroadcast(ctx, needOwner);
      return;

    case 'backup':
      await handleBackup(ctx, needOwner);
      return;

    case 'restore-info':
      await reply(
        chatJid,
        [
          '*Cara memulihkan backup VPSKu Bot*',
          '1. Hentikan bot dari aplikasi VPSKu.',
          '2. Salin berkas backup-*.vpskubak ke folder bot di server/perangkat.',
          '3. Isi VPSKU_BACKUP_PASSWORD dengan kata sandi saat backup dibuat.',
          '4. Jalankan: node bot.js --restore backup-YYYYMMDD-HHmm.vpskubak',
          '5. Nyalakan lagi bot; sesi lama langsung terpakai tanpa pairing ulang.',
          'Berkas backup tidak pernah dikirim lewat chat demi keamanan sesi.',
        ].join('\n'),
      );
      return;

    default:
      await reply(chatJid, `Perintah .${cmd.name} tidak dikenal. Ketik .menu untuk daftar perintah.`);
  }
}

// Di grup: admin/owner. Di chat pribadi: owner saja (balasan otomatis global).
async function needAdminOrOwnerPrivate(ctx) {
  if (ctx.isOwner || (ctx.isGroup && ctx.senderIsAdmin)) return true;
  await reply(
    ctx.chatJid,
    ctx.isGroup
      ? 'Perintah ini hanya untuk admin grup atau owner.'
      : 'Perintah ini hanya untuk owner bot.',
  );
  return false;
}

async function handleBroadcast(ctx, needOwner) {
  const { chatJid, cmd } = ctx;
  if (!(await needOwner())) return;

  // Langkah kedua: .broadcast konfirmasi <kode>  (atau .broadcast <kode>)
  const confirmMatch =
    cmd.argsText.match(/^konfirmasi\s+(\d{4})$/i) || cmd.argsText.match(/^(\d{4})$/);
  if (confirmMatch) {
    const result = broadcastConfirm.confirm({
      ownerJid: ctx.senderJid,
      code: confirmMatch[1],
    });
    if (!result.ok) {
      const reasons = {
        'tidak-ada-pending': 'Tidak ada broadcast yang menunggu konfirmasi. Mulai dengan .broadcast <teks>.',
        kedaluwarsa: 'Kode konfirmasi sudah kedaluwarsa (60 detik). Ulangi .broadcast <teks>.',
        'kode-salah': 'Kode konfirmasi salah. Periksa lagi kode 4 digitnya.',
        'bukan-owner': 'Konfirmasi hanya bisa dari owner yang meminta broadcast.',
      };
      await reply(chatJid, reasons[result.reason] || 'Konfirmasi broadcast gagal.');
      return;
    }
    await reply(chatJid, 'Konfirmasi diterima. Broadcast berjalan, laporan menyusul.');
    runBroadcast(result).catch((err) => errorLog(`Galat broadcast: ${err.message}`));
    return;
  }

  // Langkah pertama: ringkasan + kode konfirmasi.
  const text = cmd.argsText.trim();
  if (!text) {
    await reply(chatJid, 'Pakai: .broadcast <teks pengumuman>');
    return;
  }
  let groupCount = 0;
  try {
    groupCount = Object.keys(await sock.groupFetchAllParticipating()).length;
  } catch (err) {
    warnLog(`Gagal membaca daftar grup: ${err.message}`);
    await reply(chatJid, 'Daftar grup belum terbaca, coba lagi sebentar.');
    return;
  }
  const req = broadcastConfirm.request({ ownerJid: ctx.senderJid, text, groupCount });
  if (!req.ok) {
    await reply(chatJid, 'Bot belum menjadi anggota grup mana pun, broadcast dibatalkan.');
    return;
  }
  await reply(
    chatJid,
    [
      '*Konfirmasi broadcast*',
      `Teks: "${text}"`,
      `Tujuan: ${req.groupLimit} grup${req.truncated ? ' (dibatasi 20 grup pertama)' : ''}, jeda 3-6 detik antar grup.`,
      `Kirim ".broadcast konfirmasi ${req.code}" dalam 60 detik untuk menjalankan.`,
    ].join('\n'),
  );
}

async function runBroadcast({ text, groupLimit }) {
  const groups = Object.keys(await sock.groupFetchAllParticipating()).slice(0, groupLimit);
  let sent = 0;
  let failed = 0;
  for (const [i, groupJid] of groups.entries()) {
    try {
      await sock.sendMessage(groupJid, { text });
      sent += 1;
    } catch (err) {
      failed += 1;
      warnLog(`Broadcast gagal ke satu grup: ${err.message}`);
    }
    if (i < groups.length - 1) await sleep(broadcastDelayMs());
  }
  info(`Broadcast selesai: ${sent} terkirim, ${failed} gagal.`);
  if (db.owner) {
    try {
      await reply(phoneToJid(db.owner), `Broadcast selesai: ${sent} grup terkirim, ${failed} gagal.`);
    } catch { /* laporan ke owner bersifat tambahan */ }
  }
}

async function handleBackup(ctx, needOwner) {
  const { chatJid } = ctx;
  if (!(await needOwner())) return;
  const password = process.env.VPSKU_BACKUP_PASSWORD || '';
  if (!password) {
    await reply(
      chatJid,
      'Backup ditolak: VPSKU_BACKUP_PASSWORD belum diisi di lingkungan bot. Isi kata sandi minimal 8 karakter lalu mulai ulang bot.',
    );
    return;
  }
  if (password.length < 8) {
    await reply(chatJid, 'Backup ditolak: kata sandi backup minimal 8 karakter.');
    return;
  }
  persist(); // pastikan db.json terbaru ikut terbackup
  try {
    const files = collectBackupFiles(HOME);
    const content = encryptBackup(files, password);
    let fileName = `backup-${fileStamp()}.vpskubak`;
    let counter = 2;
    while (fs.existsSync(path.join(HOME, fileName))) {
      fileName = `backup-${fileStamp()}-${counter}.vpskubak`;
      counter += 1;
    }
    fs.writeFileSync(path.join(HOME, fileName), content, { mode: 0o600 });
    info(`Backup terenkripsi dibuat: ${fileName} (${Object.keys(files).length} berkas sesi).`);
    await reply(
      chatJid,
      `Backup terenkripsi dibuat di folder bot: ${fileName}. Berkas sesi tidak dikirim lewat chat; ambil dari folder bot dan simpan kata sandinya baik-baik.`,
    );
  } catch (err) {
    errorLog(`Backup gagal: ${err.message}`);
    await reply(chatJid, `Backup gagal: ${err.message}`);
  }
}

// --- Penjadwal pengingat: periksa tiap 20 detik ---
setInterval(() => {
  const due = takeDueReminders(db);
  if (!due.length) return;
  persist();
  for (const reminder of due) {
    const phone = jidToPhone(reminder.userJid);
    const text = phone
      ? `@${phone}, pengingat: ${reminder.text}`
      : `Pengingat: ${reminder.text}`;
    const send = sock
      ? sock.sendMessage(reminder.chatJid, {
          text,
          ...(reminder.userJid ? { mentions: [reminder.userJid] } : {}),
        })
      : Promise.reject(new Error('bot belum terhubung'));
    send.catch((err) => {
      warnLog(`Pengingat gagal terkirim, dijadwalkan ulang 1 menit: ${err.message}`);
      reminder.dueAt = Date.now() + 60_000;
      db.reminders.push(reminder);
      persist();
    });
  }
}, 20_000).unref?.();

for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => {
    stopping = true;
    persist();
    info('Bot berhenti.');
    process.exit(0);
  });
}
process.on('unhandledRejection', (err) => {
  errorLog(`Galat tak tertangani: ${err?.message || err}`);
});

info(`${BOT_NAME} v${BOT_VERSION} mulai. Folder data: ${HOME}`);
connect().catch((err) => {
  errorLog(`Gagal mulai: ${err.message}`);
  scheduleReconnect(nextBackoff(), 'galat awal');
});
