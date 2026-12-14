// Pengingat persisten: tambah, urai argumen, dan ambil yang jatuh tempo.
import crypto from 'node:crypto';

export const MAX_REMINDER_MINUTES = 7 * 24 * 60; // seminggu

/** Urai argumen ".ingatkan <menit> <teks>". Null bila tidak valid. */
export function parseReminderArgs(args) {
  if (!Array.isArray(args) || args.length < 2) return null;
  const minutes = Number(args[0]);
  if (!Number.isInteger(minutes) || minutes < 1 || minutes > MAX_REMINDER_MINUTES) return null;
  const text = args.slice(1).join(' ').trim();
  if (!text) return null;
  return { minutes, text };
}

export function addReminder(db, { chatJid, userJid, text, minutes, now = Date.now() }) {
  const reminder = {
    id: crypto.randomBytes(6).toString('hex'),
    chatJid,
    userJid,
    text,
    createdAt: now,
    dueAt: now + minutes * 60_000,
  };
  db.reminders.push(reminder);
  return reminder;
}

/** Pengingat yang sudah jatuh tempo, tanpa menghapusnya. */
export function peekDueReminders(db, now = Date.now()) {
  return db.reminders.filter((r) => r.dueAt <= now);
}

/** Ambil sekaligus hapus pengingat yang jatuh tempo. */
export function takeDueReminders(db, now = Date.now()) {
  const due = peekDueReminders(db, now);
  if (due.length) {
    const dueIds = new Set(due.map((r) => r.id));
    db.reminders = db.reminders.filter((r) => !dueIds.has(r.id));
  }
  return due;
}
