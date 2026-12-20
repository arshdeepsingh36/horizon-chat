import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';
import dotenv from 'dotenv';
import pg from 'pg';
import sqlite3 from 'sqlite3';
import { sanitizeMediaUrl } from './r2.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

if (fs.existsSync(path.resolve(__dirname, '.env'))) {
  dotenv.config({ path: path.resolve(__dirname, '.env') });
} else {
  dotenv.config();
}

const DATABASE_URL = process.env.DATABASE_URL;

let isPg = false;
let pgPool = null;
let sqliteDb = null;

async function initSqlite() {
  console.log('[DB] Initializing local SQLite database...');
  const dataDir = path.join(__dirname, 'data');
  if (!fs.existsSync(dataDir)) {
    fs.mkdirSync(dataDir, { recursive: true });
  }
  const dbPath = path.join(dataDir, 'horizon_chat.db');

  sqliteDb = new sqlite3.Database(dbPath);
  isPg = false;

  await new Promise((resolve, reject) => {
    sqliteDb.serialize(() => {
      sqliteDb.run(`
        CREATE TABLE IF NOT EXISTS accounts (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          username TEXT UNIQUE NOT NULL COLLATE NOCASE,
          password_hash TEXT NOT NULL,
          created_at DATETIME DEFAULT CURRENT_TIMESTAMP
        );
      `, (err) => {
        if (err) return reject(err);
      });

      sqliteDb.run(`
        CREATE INDEX IF NOT EXISTS idx_accounts_username ON accounts(username);
      `);

      sqliteDb.run(`
        CREATE TABLE IF NOT EXISTS messages (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          sender_id INTEGER NOT NULL,
          recipient_id INTEGER NOT NULL,
          message_text TEXT,
          attachment_type TEXT DEFAULT 'NONE',
          attachment_url TEXT,
          thumbnail_blur TEXT,
          file_size_bytes INTEGER DEFAULT 0,
          status TEXT DEFAULT 'SENT',
          reply_to_id INTEGER,
          created_at DATETIME DEFAULT CURRENT_TIMESTAMP
        );
      `);

      sqliteDb.run(`
        CREATE INDEX IF NOT EXISTS idx_messages_pair_cursor 
        ON messages(sender_id, recipient_id, id DESC);
      `);

      // SQLite dynamic column migrations
      sqliteDb.run(`ALTER TABLE accounts ADD COLUMN avatar_url TEXT;`, () => {});
      sqliteDb.run(`ALTER TABLE accounts ADD COLUMN display_name TEXT;`, () => {});
      sqliteDb.run(`ALTER TABLE accounts ADD COLUMN bio_status TEXT DEFAULT 'Hey there! I am using Horizon Chat.';`, () => {});
      sqliteDb.run(`ALTER TABLE accounts ADD COLUMN last_seen DATETIME DEFAULT CURRENT_TIMESTAMP;`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN is_view_once INTEGER DEFAULT 0;`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN is_viewed INTEGER DEFAULT 0;`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN r2_key TEXT;`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN reactions TEXT DEFAULT '{}';`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN is_pinned INTEGER DEFAULT 0;`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN is_edited INTEGER DEFAULT 0;`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN deleted_for_everyone INTEGER DEFAULT 0;`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN deleted_by_users TEXT DEFAULT '[]';`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN read_at DATETIME;`, () => {});
      sqliteDb.run(`ALTER TABLE messages ADD COLUMN seen_at DATETIME;`, () => {});
      sqliteDb.run(`ALTER TABLE accounts ADD COLUMN is_admin INTEGER DEFAULT 0;`, () => {});
      sqliteDb.run(`ALTER TABLE accounts ADD COLUMN is_superuser INTEGER DEFAULT 0;`, () => {});
      sqliteDb.run(`ALTER TABLE accounts ADD COLUMN is_active INTEGER DEFAULT 1;`, () => {});
      sqliteDb.run(`ALTER TABLE accounts ADD COLUMN reset_token TEXT;`, () => {});
      sqliteDb.run(`ALTER TABLE accounts ADD COLUMN reset_token_expires DATETIME;`, () => {});
      sqliteDb.run(`
        CREATE VIEW IF NOT EXISTS users AS
        SELECT id, username, password_hash AS password, display_name, avatar_url, bio_status, is_admin, is_active, last_seen, created_at
        FROM accounts;
      `, () => {});

      sqliteDb.run(`
        CREATE TABLE IF NOT EXISTS user_blocks (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          blocker_id INTEGER NOT NULL,
          blocked_id INTEGER NOT NULL,
          created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
          UNIQUE(blocker_id, blocked_id)
        );
      `);

      sqliteDb.run(`
        CREATE TABLE IF NOT EXISTS user_reports (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          reporter_id INTEGER NOT NULL,
          reported_id INTEGER NOT NULL,
          reason TEXT NOT NULL,
          created_at DATETIME DEFAULT CURRENT_TIMESTAMP
        );
      `);

      sqliteDb.run(`
        CREATE TABLE IF NOT EXISTS user_push_tokens (
          id INTEGER PRIMARY KEY AUTOINCREMENT,
          user_id INTEGER NOT NULL,
          token TEXT NOT NULL,
          device_type TEXT DEFAULT 'web',
          created_at DATETIME DEFAULT CURRENT_TIMESTAMP,
          updated_at DATETIME DEFAULT CURRENT_TIMESTAMP,
          UNIQUE(user_id, token)
        );
      `, () => {
        resolve();
      });
    });
  });

  console.log('[DB] SQLite initialized at ' + dbPath + ' (Phase 2b).');
}

export async function initDb() {
  const isSampleNeonUrl = !DATABASE_URL || DATABASE_URL.includes('username:password') || DATABASE_URL.includes('ep-sample-123456');
  if (DATABASE_URL && !isSampleNeonUrl) {
    try {
      console.log('[DB] Connecting to PostgreSQL (Neon/External)...');
      pgPool = new pg.Pool({
        connectionString: DATABASE_URL,
        ssl: { rejectUnauthorized: false },
        max: 10,
        idleTimeoutMillis: 30000,
        connectionTimeoutMillis: 5000
      });

      // Test connection
      await pgPool.query('SELECT 1');
      isPg = true;

      // Accounts Table (TRD v2.0.0)
      await pgPool.query(`
        CREATE TABLE IF NOT EXISTS accounts (
          id SERIAL PRIMARY KEY,
          username VARCHAR(32) UNIQUE NOT NULL,
          password_hash VARCHAR(255) NOT NULL,
          created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
        );
        CREATE INDEX IF NOT EXISTS idx_accounts_username ON accounts(username);
      `);

      // Messages Table with Cursor Index (TRD v2.0.0)
      await pgPool.query(`
        CREATE TABLE IF NOT EXISTS messages (
          id BIGSERIAL PRIMARY KEY,
          sender_id INT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
          recipient_id INT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
          message_text TEXT,
          attachment_type VARCHAR(20) DEFAULT 'NONE',
          attachment_url TEXT,
          r2_key TEXT,
          thumbnail_blur TEXT,
          file_size_bytes BIGINT DEFAULT 0,
          status VARCHAR(16) DEFAULT 'SENT',
          is_view_once BOOLEAN DEFAULT FALSE,
          is_viewed BOOLEAN DEFAULT FALSE,
          reply_to_id BIGINT REFERENCES messages(id) ON DELETE SET NULL,
          created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
        );
        CREATE INDEX IF NOT EXISTS idx_messages_pair_cursor 
        ON messages(sender_id, recipient_id, id DESC);

        -- Safe migrations for existing deployments
        ALTER TABLE accounts ADD COLUMN IF NOT EXISTS avatar_url TEXT;
        ALTER TABLE accounts ADD COLUMN IF NOT EXISTS display_name TEXT;
        ALTER TABLE accounts ADD COLUMN IF NOT EXISTS bio_status TEXT DEFAULT 'Hey there! I am using Horizon Chat.';
        ALTER TABLE accounts ADD COLUMN IF NOT EXISTS last_seen TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP;
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS is_view_once BOOLEAN DEFAULT FALSE;
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS is_viewed BOOLEAN DEFAULT FALSE;
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS r2_key TEXT;
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS reactions TEXT DEFAULT '{}';
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS is_pinned BOOLEAN DEFAULT FALSE;
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS is_edited BOOLEAN DEFAULT FALSE;
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS deleted_for_everyone BOOLEAN DEFAULT FALSE;
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS deleted_by_users TEXT DEFAULT '[]';
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS read_at TIMESTAMP WITH TIME ZONE;
        ALTER TABLE messages ADD COLUMN IF NOT EXISTS seen_at TIMESTAMP WITH TIME ZONE;
        ALTER TABLE accounts ADD COLUMN IF NOT EXISTS is_admin BOOLEAN DEFAULT FALSE;
        ALTER TABLE accounts ADD COLUMN IF NOT EXISTS is_superuser BOOLEAN DEFAULT FALSE;
        ALTER TABLE accounts ADD COLUMN IF NOT EXISTS is_active BOOLEAN DEFAULT TRUE;
        ALTER TABLE accounts ADD COLUMN IF NOT EXISTS reset_token TEXT;
        ALTER TABLE accounts ADD COLUMN IF NOT EXISTS reset_token_expires TIMESTAMP WITH TIME ZONE;

        CREATE OR REPLACE VIEW users AS
        SELECT id, username, password_hash AS password, display_name, avatar_url, bio_status, is_admin, is_active, last_seen, created_at
        FROM accounts;

        CREATE TABLE IF NOT EXISTS user_blocks (
          id SERIAL PRIMARY KEY,
          blocker_id INT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
          blocked_id INT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
          created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
          UNIQUE (blocker_id, blocked_id)
        );

        CREATE TABLE IF NOT EXISTS user_reports (
          id SERIAL PRIMARY KEY,
          reporter_id INT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
          reported_id INT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
          reason TEXT NOT NULL,
          created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
        );

        CREATE TABLE IF NOT EXISTS user_push_tokens (
          id SERIAL PRIMARY KEY,
          user_id INT NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
          token TEXT NOT NULL,
          device_type VARCHAR(20) DEFAULT 'web',
          created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
          updated_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
          UNIQUE (user_id, token)
        );

        CREATE INDEX IF NOT EXISTS idx_push_tokens_user_id ON user_push_tokens(user_id);
      `);

      console.log('[DB] PostgreSQL initialized successfully (Phase 2b).');
      return;
    } catch (err) {
      console.warn('[DB] PostgreSQL connection failed, falling back to SQLite:', err.message);
      pgPool = null;
    }
  }

  await initSqlite();
}

// User Formatting Helper
export function formatUser(u) {
  if (!u) return null;
  return {
    id: Number(u.id),
    username: u.username,
    password_hash: u.password_hash,
    passwordHash: u.password_hash,
    displayName: u.display_name || u.displayName || u.username,
    display_name: u.display_name || u.displayName || u.username,
    bioStatus: u.bio_status || u.bioStatus || 'Hey there! I am using Horizon Chat.',
    bio_status: u.bio_status || u.bioStatus || 'Hey there! I am using Horizon Chat.',
    avatarUrl: u.avatar_url || u.avatarUrl || null,
    avatar_url: u.avatar_url || u.avatarUrl || null,
    lastSeen: u.last_seen || u.lastSeen || null,
    last_seen: u.last_seen || u.lastSeen || null,
    isAdmin: Boolean(u.is_admin || u.is_superuser),
    is_admin: Boolean(u.is_admin || u.is_superuser),
    isActive: u.is_active === undefined || u.is_active === null ? true : (u.is_active === 1 || u.is_active === true || u.is_active === '1'),
    is_active: u.is_active === undefined || u.is_active === null ? true : (u.is_active === 1 || u.is_active === true || u.is_active === '1'),
    resetToken: u.reset_token || null,
    reset_token: u.reset_token || null,
    resetTokenExpires: u.reset_token_expires || null,
    reset_token_expires: u.reset_token_expires || null,
    createdAt: u.created_at || u.createdAt || null,
    created_at: u.created_at || u.createdAt || null
  };
}

// User Methods
export async function findUserByUsername(username) {
  const normalized = username.trim();
  if (isPg) {
    const res = await pgPool.query(
      'SELECT * FROM accounts WHERE LOWER(username) = LOWER($1) LIMIT 1',
      [normalized]
    );
    return res.rows[0] ? formatUser(res.rows[0]) : null;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.get(
        'SELECT * FROM accounts WHERE LOWER(username) = LOWER(?) LIMIT 1',
        [normalized],
        (err, row) => {
          if (err) return reject(err);
          resolve(row ? formatUser(row) : null);
        }
      );
    });
  }
}

export async function findUserById(id) {
  if (isPg) {
    const res = await pgPool.query(
      'SELECT * FROM accounts WHERE id = $1 LIMIT 1',
      [id]
    );
    return res.rows[0] ? formatUser(res.rows[0]) : null;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.get(
        'SELECT * FROM accounts WHERE id = ? LIMIT 1',
        [id],
        (err, row) => {
          if (err) return reject(err);
          resolve(row ? formatUser(row) : null);
        }
      );
    });
  }
}

export async function createUser(username, passwordHash, displayName = null, isAdmin = false) {
  const clean = username.trim();
  const dName = displayName || clean;
  if (isPg) {
    const res = await pgPool.query(
      'INSERT INTO accounts (username, password_hash, display_name, is_admin) VALUES ($1, $2, $3, $4) RETURNING *',
      [clean, passwordHash, dName, Boolean(isAdmin)]
    );
    return formatUser(res.rows[0]);
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        'INSERT INTO accounts (username, password_hash, display_name, is_admin) VALUES (?, ?, ?, ?)',
        [clean, passwordHash, dName, isAdmin ? 1 : 0],
        function (err) {
          if (err) return reject(err);
          sqliteDb.get('SELECT * FROM accounts WHERE id = ?', [this.lastID], (err2, row) => {
            if (err2) return reject(err2);
            resolve(formatUser(row));
          });
        }
      );
    });
  }
}

export async function lookupUser(query) {
  const clean = query.trim().toLowerCase();
  if (isPg) {
    const res = await pgPool.query(
      'SELECT * FROM accounts WHERE LOWER(username) = LOWER($1) LIMIT 1',
      [clean]
    );
    return res.rows[0] ? formatUser(res.rows[0]) : null;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.get(
        'SELECT * FROM accounts WHERE LOWER(username) = LOWER(?) LIMIT 1',
        [clean],
        (err, row) => {
          if (err) return reject(err);
          resolve(row ? formatUser(row) : null);
        }
      );
    });
  }
}

export async function updateUserLastSeen(userId) {
  if (isPg) {
    await pgPool.query('UPDATE accounts SET last_seen = CURRENT_TIMESTAMP WHERE id = $1', [userId]);
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run('UPDATE accounts SET last_seen = CURRENT_TIMESTAMP WHERE id = ?', [userId], (err) => {
        if (err) return reject(err);
        resolve();
      });
    });
  }
}

export async function blockUser(blockerId, blockedId) {
  if (isPg) {
    await pgPool.query(
      'INSERT INTO user_blocks (blocker_id, blocked_id) VALUES ($1, $2) ON CONFLICT (blocker_id, blocked_id) DO NOTHING',
      [blockerId, blockedId]
    );
    return true;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        'INSERT OR IGNORE INTO user_blocks (blocker_id, blocked_id) VALUES (?, ?)',
        [blockerId, blockedId],
        (err) => {
          if (err) return reject(err);
          resolve(true);
        }
      );
    });
  }
}

export async function unblockUser(blockerId, blockedId) {
  if (isPg) {
    await pgPool.query('DELETE FROM user_blocks WHERE blocker_id = $1 AND blocked_id = $2', [blockerId, blockedId]);
    return true;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run('DELETE FROM user_blocks WHERE blocker_id = ? AND blocked_id = ?', [blockerId, blockedId], (err) => {
        if (err) return reject(err);
        resolve(true);
      });
    });
  }
}

export async function isUserBlocked(userA, userB) {
  if (isPg) {
    const res = await pgPool.query(
      'SELECT id FROM user_blocks WHERE (blocker_id = $1 AND blocked_id = $2) OR (blocker_id = $2 AND blocked_id = $1) LIMIT 1',
      [userA, userB]
    );
    return res.rows.length > 0;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.get(
        'SELECT id FROM user_blocks WHERE (blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?) LIMIT 1',
        [userA, userB, userB, userA],
        (err, row) => {
          if (err) return reject(err);
          resolve(!!row);
        }
      );
    });
  }
}

export async function reportUser(reporterId, reportedId, reason) {
  if (isPg) {
    await pgPool.query(
      'INSERT INTO user_reports (reporter_id, reported_id, reason) VALUES ($1, $2, $3)',
      [reporterId, reportedId, reason]
    );
    return true;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        'INSERT INTO user_reports (reporter_id, reported_id, reason) VALUES (?, ?, ?)',
        [reporterId, reportedId, reason],
        (err) => {
          if (err) return reject(err);
          resolve(true);
        }
      );
    });
  }
}

export async function clearConversationMessages(userId, partnerId) {
  if (isPg) {
    await pgPool.query(
      'DELETE FROM messages WHERE (sender_id = $1 AND recipient_id = $2) OR (sender_id = $2 AND recipient_id = $1)',
      [userId, partnerId]
    );
    return true;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        'DELETE FROM messages WHERE (sender_id = ? AND recipient_id = ?) OR (sender_id = ? AND recipient_id = ?)',
        [userId, partnerId, partnerId, userId],
        (err) => {
          if (err) return reject(err);
          resolve(true);
        }
      );
    });
  }
}

export async function updateUserProfile(userId, { displayName, bioStatus, avatarUrl }) {
  const cleanAvatar = avatarUrl !== undefined ? (avatarUrl ? sanitizeMediaUrl(avatarUrl) : null) : undefined;
  if (isPg) {
    const res = await pgPool.query(
      `UPDATE accounts 
       SET display_name = COALESCE($1, display_name),
           bio_status = COALESCE($2, bio_status),
           avatar_url = COALESCE($3, avatar_url)
       WHERE id = $4
       RETURNING id, username, display_name, bio_status, avatar_url`,
      [displayName, bioStatus, cleanAvatar, userId]
    );
    return res.rows[0] || null;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        `UPDATE accounts 
         SET display_name = COALESCE(?, display_name),
             bio_status = COALESCE(?, bio_status),
             avatar_url = COALESCE(?, avatar_url)
         WHERE id = ?`,
        [displayName, bioStatus, cleanAvatar, userId],
        function (err) {
          if (err) return reject(err);
          sqliteDb.get(
            'SELECT id, username, display_name, bio_status, avatar_url FROM accounts WHERE id = ?',
            [userId],
            (err2, row) => {
              if (err2) return reject(err2);
              resolve(row || null);
            }
          );
        }
      );
    });
  }
}

export async function updateUserPassword(userId, newPasswordHash) {
  if (isPg) {
    await pgPool.query('UPDATE accounts SET password_hash = $1 WHERE id = $2', [newPasswordHash, userId]);
    return true;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run('UPDATE accounts SET password_hash = ? WHERE id = ?', [newPasswordHash, userId], (err) => {
        if (err) return reject(err);
        resolve(true);
      });
    });
  }
}

// Cursor-based Pagination Query (TRD v2.0.0 + Phase 2 + Phase 2C)
function formatMessage(r) {
  if (!r) return null;
  const rawText = r.message_text ?? r.text ?? r.messageText ?? '';
  const senderId = Number(r.sender_id ?? r.senderId);
  const recipientId = Number(r.recipient_id ?? r.recipientId);
  const createdAt = r.created_at ?? r.createdAt;
  const attachmentType = r.attachment_type ?? r.attachmentType ?? 'NONE';
  const attachmentUrl = r.attachment_url ?? r.attachmentUrl ?? null;
  const thumbnailBlur = r.thumbnail_blur ?? r.thumbnailBlur ?? null;
  const fileSizeBytes = Number(r.file_size_bytes ?? r.fileSizeBytes ?? 0);
  const status = r.status || 'SENT';
  const isViewOnce = Boolean(r.is_view_once ?? r.isViewOnce);
  const isViewed = Boolean(r.is_view_viewed ?? r.is_viewed ?? r.isViewed);
  const replyToId = r.reply_to_id ? Number(r.reply_to_id) : (r.replyToId ? Number(r.replyToId) : null);
  const id = Number(r.id);

  const isPinned = Boolean(r.is_pinned ?? r.isPinned);
  const isEdited = Boolean(r.is_edited ?? r.isEdited);
  const deletedForEveryone = Boolean(r.deleted_for_everyone ?? r.deletedForEveryone);

  let reactions = {};
  try {
    const rRaw = r.reactions;
    reactions = typeof rRaw === 'string' ? JSON.parse(rRaw || '{}') : (rRaw || {});
    if (!reactions || typeof reactions !== 'object' || Array.isArray(reactions)) {
      reactions = {};
    }
  } catch (e) {
    reactions = {};
  }

  let deletedByUsers = [];
  try {
    const dRaw = r.deleted_by_users;
    deletedByUsers = typeof dRaw === 'string' ? JSON.parse(dRaw || '[]') : (dRaw || []);
  } catch (e) {
    deletedByUsers = [];
  }

  const displayText = deletedForEveryone ? 'This message was deleted' : rawText;
  const displayAttachmentType = deletedForEveryone ? 'NONE' : attachmentType;
  const displayAttachmentUrl = deletedForEveryone ? null : (attachmentUrl ? sanitizeMediaUrl(attachmentUrl) : null);
  const r2Key = r.r2_key ?? r.r2Key ?? null;
  const displayR2Key = deletedForEveryone ? null : r2Key;
  const displayThumbnailBlur = deletedForEveryone ? null : thumbnailBlur;
  const displayFileSize = deletedForEveryone ? 0 : fileSizeBytes;

  return {
    id,
    senderId,
    sender_id: senderId,
    recipientId,
    recipient_id: recipientId,
    text: displayText,
    messageText: displayText,
    message_text: displayText,
    attachmentType: displayAttachmentType,
    attachment_type: displayAttachmentType,
    attachmentUrl: displayAttachmentUrl,
    attachment_url: displayAttachmentUrl,
    mediaUrl: displayAttachmentUrl,
    media_url: displayAttachmentUrl,
    r2Key: displayR2Key,
    r2_key: displayR2Key,
    thumbnailBlur: displayThumbnailBlur,
    thumbnail_blur: displayThumbnailBlur,
    fileSizeBytes: displayFileSize,
    file_size_bytes: displayFileSize,
    status,
    isViewOnce,
    is_view_once: isViewOnce,
    isViewed,
    is_view_viewed: isViewed,
    is_viewed: isViewed,
    replyToId,
    reply_to_id: replyToId,
    reactions,
    isPinned,
    is_pinned: isPinned,
    isEdited,
    is_edited: isEdited,
    deletedForEveryone,
    deleted_for_everyone: deletedForEveryone,
    deletedByUsers,
    deleted_by_users: deletedByUsers,
    readAt: r.read_at ?? r.readAt ?? null,
    read_at: r.read_at ?? r.readAt ?? null,
    seenAt: r.seen_at ?? r.seenAt ?? r.read_at ?? r.readAt ?? null,
    seen_at: r.seen_at ?? r.seenAt ?? r.read_at ?? r.readAt ?? null,
    createdAt,
    created_at: createdAt
  };
}

export async function getMessagesCursor(currentUserId, targetUserId, cursorId = null, limit = 100) {
  const safeLimit = Math.min(parseInt(limit, 10) || 100, 100);

  if (isPg) {
    let query;
    let params;
    if (cursorId) {
      query = `
        SELECT id, sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id, reactions, is_pinned, deleted_for_everyone, deleted_by_users, read_at, seen_at, created_at
        FROM messages
        WHERE ((sender_id = $1 AND recipient_id = $2) OR (sender_id = $2 AND recipient_id = $1))
          AND id < $3
        ORDER BY id DESC
        LIMIT $4
      `;
      params = [currentUserId, targetUserId, cursorId, safeLimit];
    } else {
      query = `
        SELECT id, sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id, reactions, is_pinned, deleted_for_everyone, deleted_by_users, read_at, seen_at, created_at
        FROM messages
        WHERE ((sender_id = $1 AND recipient_id = $2) OR (sender_id = $2 AND recipient_id = $1))
        ORDER BY id DESC
        LIMIT $3
      `;
      params = [currentUserId, targetUserId, safeLimit];
    }
    const res = await pgPool.query(query, params);
    return res.rows
      .map(formatMessage)
      .filter(m => !m.deletedByUsers.includes(Number(currentUserId)))
      .reverse();
  } else {
    let query;
    let params;
    if (cursorId) {
      query = `
        SELECT id, sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id, reactions, is_pinned, deleted_for_everyone, deleted_by_users, read_at, seen_at, created_at
        FROM messages
        WHERE ((sender_id = ? AND recipient_id = ?) OR (sender_id = ? AND recipient_id = ?))
          AND id < ?
        ORDER BY id DESC
        LIMIT ?
      `;
      params = [currentUserId, targetUserId, targetUserId, currentUserId, cursorId, safeLimit];
    } else {
      query = `
        SELECT id, sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id, reactions, is_pinned, deleted_for_everyone, deleted_by_users, read_at, seen_at, created_at
        FROM messages
        WHERE ((sender_id = ? AND recipient_id = ?) OR (sender_id = ? AND recipient_id = ?))
        ORDER BY id DESC
        LIMIT ?
      `;
      params = [currentUserId, targetUserId, targetUserId, currentUserId, safeLimit];
    }
    return new Promise((resolve, reject) => {
      sqliteDb.all(query, params, (err, rows) => {
        if (err) return reject(err);
        const mapped = (rows || [])
          .map(formatMessage)
          .filter(m => !m.deletedByUsers.includes(Number(currentUserId)))
          .reverse();
        resolve(mapped);
      });
    });
  }
}

export async function saveMessageTRD({ 
  senderId, 
  recipientId, 
  text, 
  attachmentType = 'NONE', 
  attachmentUrl = null, 
  mediaUrl = null,
  r2Key = null,
  r2_key = null,
  thumbnailBlur = null, 
  fileSizeBytes = 0, 
  status = 'SENT', 
  isViewOnce = false,
  replyToId = null 
}) {
  const rawAttachment = mediaUrl || attachmentUrl;
  const finalAttachmentUrl = rawAttachment ? sanitizeMediaUrl(rawAttachment) : null;
  const finalR2Key = r2Key || r2_key || null;

  if (isPg) {
    const res = await pgPool.query(
      `INSERT INTO messages (sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id)
       VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, FALSE, $11)
       RETURNING id, sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id, created_at`,
      [senderId, recipientId, text, attachmentType, finalAttachmentUrl, finalR2Key, thumbnailBlur, fileSizeBytes, status, isViewOnce, replyToId]
    );
    return formatMessage(res.rows[0]);
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        `INSERT INTO messages (sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?)`,
        [senderId, recipientId, text, attachmentType, finalAttachmentUrl, finalR2Key, thumbnailBlur, fileSizeBytes, status, isViewOnce ? 1 : 0, replyToId],
        function (err) {
          if (err) return reject(err);
          const newId = this.lastID;
          sqliteDb.get(
            `SELECT id, sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id, created_at FROM messages WHERE id = ?`,
            [newId],
            (err2, row) => {
              if (err2) return reject(err2);
              resolve(formatMessage(row));
            }
          );
        }
      );
    });
  }
}

export async function markMediaViewed(messageId) {
  if (isPg) {
    const res = await pgPool.query(
      'UPDATE messages SET is_viewed = TRUE WHERE id = $1 RETURNING id, sender_id, recipient_id, is_view_once, is_viewed',
      [messageId]
    );
    return res.rows[0] ? formatMessage(res.rows[0]) : null;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run('UPDATE messages SET is_viewed = 1 WHERE id = ?', [messageId], function (err) {
        if (err) return reject(err);
        sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err2, row) => {
          if (err2) return reject(err2);
          resolve(row ? formatMessage(row) : null);
        });
      });
    });
  }
}

export async function updateMessageStatus(messageId, status) {
  if (isPg) {
    let res;
    if (status === 'READ' || status === 'SEEN') {
      res = await pgPool.query(
        "UPDATE messages SET status = 'READ', read_at = COALESCE(read_at, CURRENT_TIMESTAMP), seen_at = COALESCE(seen_at, CURRENT_TIMESTAMP) WHERE id = $1 RETURNING *",
        [messageId]
      );
    } else {
      res = await pgPool.query(
        "UPDATE messages SET status = $1 WHERE id = $2 RETURNING *",
        [status, messageId]
      );
    }
    return res.rows[0] ? formatMessage(res.rows[0]) : null;
  } else {
    return new Promise((resolve, reject) => {
      const isRead = status === 'READ' || status === 'SEEN';
      const sql = isRead
        ? "UPDATE messages SET status = 'READ', read_at = COALESCE(read_at, datetime('now')), seen_at = COALESCE(seen_at, datetime('now')) WHERE id = ?"
        : "UPDATE messages SET status = ? WHERE id = ?";
      const params = [messageId];
      if (!isRead) params.unshift(status);
      sqliteDb.run(sql, params, (err) => {
        if (err) return reject(err);
        sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err2, row) => {
          if (err2) return reject(err2);
          resolve(row ? formatMessage(row) : null);
        });
      });
    });
  }
}

export async function getUserConversations(currentUserId) {
  const sql = `
    SELECT 
      CASE WHEN sender_id = $1 THEN recipient_id ELSE sender_id END AS partner_id,
      id, sender_id, recipient_id, message_text, attachment_type, status, is_view_once, is_viewed, read_at, created_at
    FROM messages
    WHERE (sender_id = $1 OR recipient_id = $2)
    ORDER BY id DESC
  `;

  let rows = [];
  if (isPg) {
    const res = await pgPool.query(sql, [currentUserId, currentUserId]);
    rows = res.rows;
  } else {
    const sqliteSql = `
      SELECT 
        CASE WHEN sender_id = ? THEN recipient_id ELSE sender_id END AS partner_id,
        id, sender_id, recipient_id, message_text, attachment_type, status, is_view_once, is_viewed, read_at, created_at
      FROM messages
      WHERE (sender_id = ? OR recipient_id = ?)
      ORDER BY id DESC
    `;
    rows = await new Promise((resolve, reject) => {
      sqliteDb.all(sqliteSql, [currentUserId, currentUserId], (err, resRows) => {
        if (err) return reject(err);
        resolve(resRows || []);
      });
    });
  }

  const partnerMap = new Map();
  for (const row of rows) {
    const pId = Number(row.partner_id);
    if (!partnerMap.has(pId)) {
      const formatted = formatMessage(row);
      partnerMap.set(pId, {
        partnerId: pId,
        lastMessage: formatted,
        unreadCount: 0
      });
    }

    if (pId === Number(row.sender_id) && row.status !== 'READ') {
      const entry = partnerMap.get(pId);
      entry.unreadCount++;
    }
  }

  const list = Array.from(partnerMap.values());
  for (const item of list) {
    const partner = await findUserById(item.partnerId);
    item.partnerUsername = partner?.username || `user_${item.partnerId}`;
    item.partnerDisplayName = partner?.display_name || partner?.username || `user_${item.partnerId}`;
    item.partnerAvatarUrl = partner?.avatar_url || null;
    item.partnerBioStatus = partner?.bio_status || 'Hey there! I am using Horizon Chat.';
  }

  return list;
}

export async function searchUsers(query, currentUserId) {
  const clean = `%${(query || '').trim().toLowerCase()}%`;
  if (isPg) {
    const res = await pgPool.query(
      `SELECT id, username, display_name, bio_status, avatar_url, last_seen
       FROM accounts
       WHERE id != $1 AND (LOWER(username) LIKE $2 OR LOWER(COALESCE(display_name, '')) LIKE $2)
       ORDER BY username ASC
       LIMIT 20`,
      [currentUserId, clean]
    );
    return res.rows;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.all(
        `SELECT id, username, display_name, bio_status, avatar_url, last_seen
         FROM accounts
         WHERE id != ? AND (LOWER(username) LIKE ? OR LOWER(COALESCE(display_name, '')) LIKE ?)
         ORDER BY username ASC
         LIMIT 20`,
        [currentUserId, clean, clean],
        (err, rows) => {
          if (err) return reject(err);
          resolve(rows || []);
        }
      );
    });
  }
}

export async function toggleMessageReaction(messageId, userId, emoji) {
  let messageRow;
  if (isPg) {
    const res = await pgPool.query('SELECT * FROM messages WHERE id = $1', [messageId]);
    messageRow = res.rows[0];
  } else {
    messageRow = await new Promise((resolve, reject) => {
      sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err, row) => {
        if (err) return reject(err);
        resolve(row);
      });
    });
  }

  if (!messageRow) return null;

  let reactions = {};
  try {
    const rRaw = messageRow.reactions;
    reactions = typeof rRaw === 'string' ? JSON.parse(rRaw || '{}') : (rRaw || {});
    if (!reactions || typeof reactions !== 'object' || Array.isArray(reactions)) {
      reactions = {};
    }
  } catch (e) {
    reactions = {};
  }

  const uId = Number(userId);

  // Clean invalid entries
  for (const [key, val] of Object.entries(reactions)) {
    if (!Array.isArray(val)) {
      delete reactions[key];
    }
  }

  // Toggle only the selected emoji for this user (keep all other reactions from both users)
  if (reactions[emoji] && Array.isArray(reactions[emoji]) && reactions[emoji].includes(uId)) {
    reactions[emoji] = reactions[emoji].filter(id => id !== uId);
    if (reactions[emoji].length === 0) {
      delete reactions[emoji];
    }
  } else {
    if (!reactions[emoji]) reactions[emoji] = [];
    if (!reactions[emoji].includes(uId)) {
      reactions[emoji].push(uId);
    }
  }

  const jsonStr = JSON.stringify(reactions);
  if (isPg) {
    const res = await pgPool.query(
      'UPDATE messages SET reactions = $1 WHERE id = $2 RETURNING *',
      [jsonStr, messageId]
    );
    return formatMessage(res.rows[0]);
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run('UPDATE messages SET reactions = ? WHERE id = ?', [jsonStr, messageId], function(err) {
        if (err) return reject(err);
        sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err2, row) => {
          if (err2) return reject(err2);
          resolve(formatMessage(row));
        });
      });
    });
  }
}

function parseDbTimestamp(ts) {
  if (!ts) return null;
  if (ts instanceof Date) return ts.getTime();
  const str = String(ts);
  if (str.endsWith('Z') || str.includes('+')) {
    return new Date(str).getTime();
  }
  // SQLite "YYYY-MM-DD HH:MM:SS" is stored in UTC
  return new Date(str.replace(' ', 'T') + 'Z').getTime();
}

export async function deleteMessage(messageId, userId, mode = 'me') {
  let messageRow;
  if (isPg) {
    const res = await pgPool.query('SELECT * FROM messages WHERE id = $1', [messageId]);
    messageRow = res.rows[0];
  } else {
    messageRow = await new Promise((resolve, reject) => {
      sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err, row) => {
        if (err) return reject(err);
        resolve(row);
      });
    });
  }

  if (!messageRow) return null;
  const uId = Number(userId);

  if (mode === 'everyone') {
    // 1. Only sender can delete for everyone
    const senderId = Number(messageRow.sender_id ?? messageRow.senderId);
    if (senderId !== uId) {
      const err = new Error('Only the message sender can delete this message for everyone');
      err.statusCode = 403;
      throw err;
    }

    // 2. Validate time elapsed since sent (within 60 minutes)
    const createdAtMs = parseDbTimestamp(messageRow.created_at ?? messageRow.createdAt);
    const now = Date.now();
    if (createdAtMs && (now - createdAtMs > 60 * 60 * 1000)) {
      const err = new Error('Delete for everyone is only allowed within 60 minutes of sending');
      err.statusCode = 400;
      throw err;
    }

    // 3. If seen (read_at is not null), validate time elapsed since seen (within 7 minutes)
    const readAt = messageRow.read_at ?? messageRow.readAt;
    if (readAt) {
      const readAtMs = parseDbTimestamp(readAt);
      if (readAtMs && (now - readAtMs > 7 * 60 * 1000)) {
        const err = new Error('Delete for everyone is only allowed within 7 minutes of the message being seen');
        err.statusCode = 400;
        throw err;
      }
    }

    // 4. Update message in DB: text = 'This message was deleted', wipe attachments
    if (isPg) {
      const res = await pgPool.query(
        `UPDATE messages 
         SET deleted_for_everyone = TRUE, 
             message_text = $1, 
             attachment_type = 'NONE', 
             attachment_url = NULL, 
             r2_key = NULL, 
             thumbnail_blur = NULL, 
             file_size_bytes = 0 
         WHERE id = $2 
         RETURNING *`,
        ['This message was deleted', messageId]
      );
      return formatMessage(res.rows[0]);
    } else {
      return new Promise((resolve, reject) => {
        sqliteDb.run(
          `UPDATE messages 
           SET deleted_for_everyone = 1, 
               message_text = ?, 
               attachment_type = 'NONE', 
               attachment_url = NULL, 
               r2_key = NULL, 
               thumbnail_blur = NULL, 
               file_size_bytes = 0 
           WHERE id = ?`,
          ['This message was deleted', messageId],
          function(err) {
            if (err) return reject(err);
            sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err2, row) => {
              if (err2) return reject(err2);
              resolve(formatMessage(row));
            });
          }
        );
      });
    }
  } else {
    // Delete for me
    let deletedByUsers = [];
    try {
      const dRaw = messageRow.deleted_by_users;
      deletedByUsers = typeof dRaw === 'string' ? JSON.parse(dRaw || '[]') : (dRaw || []);
    } catch (e) {
      deletedByUsers = [];
    }
    if (!deletedByUsers.includes(uId)) {
      deletedByUsers.push(uId);
    }
    const jsonStr = JSON.stringify(deletedByUsers);

    if (isPg) {
      const res = await pgPool.query(
        'UPDATE messages SET deleted_by_users = $1 WHERE id = $2 RETURNING *',
        [jsonStr, messageId]
      );
      return formatMessage(res.rows[0]);
    } else {
      return new Promise((resolve, reject) => {
        sqliteDb.run('UPDATE messages SET deleted_by_users = ? WHERE id = ?', [jsonStr, messageId], function(err) {
          if (err) return reject(err);
          sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err2, row) => {
            if (err2) return reject(err2);
            resolve(formatMessage(row));
          });
        });
      });
    }
  }
}

export async function editMessage(messageId, userId, newText) {
  const cleanText = String(newText ?? '').trim();
  if (!cleanText) return null;

  let messageRow;
  if (isPg) {
    const res = await pgPool.query('SELECT * FROM messages WHERE id = $1', [messageId]);
    messageRow = res.rows[0];
  } else {
    messageRow = await new Promise((resolve, reject) => {
      sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err, row) => {
        if (err) return reject(err);
        resolve(row);
      });
    });
  }

  if (!messageRow) return null;
  if (Number(messageRow.sender_id) !== Number(userId)) return { error: 'Unauthorized' };
  if (messageRow.deleted_for_everyone) return { error: 'Cannot edit deleted message' };

  if (isPg) {
    const res = await pgPool.query(
      'UPDATE messages SET message_text = $1, is_edited = TRUE WHERE id = $2 RETURNING *',
      [cleanText, messageId]
    );
    return formatMessage(res.rows[0]);
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        'UPDATE messages SET message_text = ?, is_edited = 1 WHERE id = ?',
        [cleanText, messageId],
        function(err) {
          if (err) return reject(err);
          sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err2, row) => {
            if (err2) return reject(err2);
            resolve(formatMessage(row));
          });
        }
      );
    });
  }
}

export async function pinMessage(messageId, isPinned = true) {
  if (isPg) {
    const res = await pgPool.query(
      'UPDATE messages SET is_pinned = $1 WHERE id = $2 RETURNING *',
      [Boolean(isPinned), messageId]
    );
    return formatMessage(res.rows[0]);
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run('UPDATE messages SET is_pinned = ? WHERE id = ?', [isPinned ? 1 : 0, messageId], function(err) {
        if (err) return reject(err);
        sqliteDb.get('SELECT * FROM messages WHERE id = ?', [messageId], (err2, row) => {
          if (err2) return reject(err2);
          resolve(formatMessage(row));
        });
      });
    });
  }
}

export async function markConversationRead(currentUserId, partnerId) {
  if (isPg) {
    await pgPool.query(
      "UPDATE messages SET status = 'READ', read_at = COALESCE(read_at, CURRENT_TIMESTAMP), seen_at = COALESCE(seen_at, CURRENT_TIMESTAMP) WHERE sender_id = $1 AND recipient_id = $2 AND status != 'READ'",
      [partnerId, currentUserId]
    );
    return true;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        "UPDATE messages SET status = 'READ', read_at = COALESCE(read_at, datetime('now')), seen_at = COALESCE(seen_at, datetime('now')) WHERE sender_id = ? AND recipient_id = ? AND status != 'READ'",
        [partnerId, currentUserId],
        (err) => {
          if (err) return reject(err);
          resolve(true);
        }
      );
    });
  }
}

export async function deleteExpiredSeenMessages() {
  try {
    if (isPg) {
      const selectRes = await pgPool.query(
        `SELECT id, sender_id, recipient_id, r2_key, attachment_url, message_text 
         FROM messages 
         WHERE (seen_at IS NOT NULL AND seen_at < NOW() - INTERVAL '24 hours') 
            OR (read_at IS NOT NULL AND read_at < NOW() - INTERVAL '24 hours')`
      );
      const expired = selectRes.rows || [];
      if (expired.length === 0) return { deletedCount: 0, expiredMessages: [] };

      const ids = expired.map(m => m.id);
      await pgPool.query('DELETE FROM messages WHERE id = ANY($1::bigint[])', [ids]);
      console.log(`[EPHEMERAL 24H CLEANUP] Deleted ${expired.length} seen messages older than 24 hours.`);
      return { deletedCount: expired.length, expiredMessages: expired.map(formatMessage) };
    } else if (sqliteDb) {
      return new Promise((resolve) => {
        sqliteDb.all(
          `SELECT id, sender_id, recipient_id, r2_key, attachment_url, message_text 
           FROM messages 
           WHERE (seen_at IS NOT NULL AND seen_at < datetime('now', '-24 hours')) 
              OR (read_at IS NOT NULL AND read_at < datetime('now', '-24 hours'))`,
          (err, rows) => {
            if (err || !rows || rows.length === 0) {
              return resolve({ deletedCount: 0, expiredMessages: [] });
            }
            const ids = rows.map(r => r.id);
            const placeholders = ids.map(() => '?').join(',');
            sqliteDb.run(`DELETE FROM messages WHERE id IN (${placeholders})`, ids, function (delErr) {
              const count = !delErr ? (this.changes || rows.length) : 0;
              console.log(`[EPHEMERAL 24H CLEANUP] Deleted ${count} seen messages older than 24 hours.`);
              resolve({ deletedCount: count, expiredMessages: rows.map(formatMessage) });
            });
          }
        );
      });
    }
  } catch (err) {
    console.error('[EPHEMERAL 24H CLEANUP ERROR]', err);
    return { deletedCount: 0, expiredMessages: [] };
  }
}

// Push Token Management (Web & Mobile Push)
export async function savePushToken(userId, token, deviceType = 'web') {
  const uId = Number(userId);
  const tokenStr = typeof token === 'object' ? JSON.stringify(token) : String(token);
  if (isPg) {
    await pgPool.query(
      `INSERT INTO user_push_tokens (user_id, token, device_type, updated_at)
       VALUES ($1, $2, $3, CURRENT_TIMESTAMP)
       ON CONFLICT (user_id, token) 
       DO UPDATE SET device_type = EXCLUDED.device_type, updated_at = CURRENT_TIMESTAMP`,
      [uId, tokenStr, deviceType]
    );
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        `INSERT INTO user_push_tokens (user_id, token, device_type, updated_at)
         VALUES (?, ?, ?, datetime('now'))
         ON CONFLICT (user_id, token)
         DO UPDATE SET device_type = excluded.device_type, updated_at = datetime('now')`,
        [uId, tokenStr, deviceType],
        (err) => {
          if (err) return reject(err);
          resolve();
        }
      );
    });
  }
}

export async function deletePushToken(userId, token) {
  const uId = Number(userId);
  const tokenStr = typeof token === 'object' ? JSON.stringify(token) : String(token);
  if (isPg) {
    await pgPool.query('DELETE FROM user_push_tokens WHERE user_id = $1 AND token = $2', [uId, tokenStr]);
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run('DELETE FROM user_push_tokens WHERE user_id = ? AND token = ?', [uId, tokenStr], (err) => {
        if (err) return reject(err);
        resolve();
      });
    });
  }
}

export async function getPushTokensByUserId(userId) {
  const uId = Number(userId);
  if (isPg) {
    const res = await pgPool.query('SELECT * FROM user_push_tokens WHERE user_id = $1', [uId]);
    return res.rows;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.all('SELECT * FROM user_push_tokens WHERE user_id = ?', [uId], (err, rows) => {
        if (err) return reject(err);
        resolve(rows || []);
      });
    });
  }
}

// Foreground / Reconnect Message Sync
export async function getUnreadOrRecentMessages(currentUserId, targetUserId = null, sinceId = null) {
  const uId = Number(currentUserId);
  const tId = targetUserId ? Number(targetUserId) : null;
  const sId = sinceId ? Number(sinceId) : null;

  if (isPg) {
    let sql = `
      SELECT id, sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id, reactions, is_pinned, deleted_for_everyone, deleted_by_users, read_at, seen_at, created_at
      FROM messages
      WHERE 1=1
    `;
    const params = [];
    if (tId) {
      params.push(uId, tId);
      sql += ` AND ((sender_id = $1 AND recipient_id = $2) OR (sender_id = $2 AND recipient_id = $1))`;
    } else {
      params.push(uId);
      sql += ` AND (recipient_id = $1 OR sender_id = $1)`;
    }
    if (sId) {
      params.push(sId);
      sql += ` AND id > $${params.length} ORDER BY id ASC LIMIT 100`;
    } else {
      // If no sinceId, only return unread incoming messages so we never re-append 100 old messages to the bottom
      sql += ` AND recipient_id = $1 AND (status != 'READ' OR (read_at IS NULL AND seen_at IS NULL)) ORDER BY id ASC LIMIT 100`;
    }

    const res = await pgPool.query(sql, params);
    const formatted = res.rows
      .map(formatMessage)
      .filter(m => !m.deletedByUsers.includes(uId));
    return formatted;
  } else {
    let sql = `
      SELECT id, sender_id, recipient_id, message_text, attachment_type, attachment_url, r2_key, thumbnail_blur, file_size_bytes, status, is_view_once, is_viewed, reply_to_id, reactions, is_pinned, deleted_for_everyone, deleted_by_users, read_at, seen_at, created_at
      FROM messages
      WHERE 1=1
    `;
    const params = [];
    if (tId) {
      params.push(uId, tId, tId, uId);
      sql += ` AND ((sender_id = ? AND recipient_id = ?) OR (sender_id = ? AND recipient_id = ?))`;
    } else {
      params.push(uId, uId);
      sql += ` AND (recipient_id = ? OR sender_id = ?)`;
    }
    if (sId) {
      params.push(sId);
      sql += ` AND id > ? ORDER BY id ASC LIMIT 100`;
    } else {
      params.push(uId);
      sql += ` AND recipient_id = ? AND (status != 'READ' OR (read_at IS NULL AND seen_at IS NULL)) ORDER BY id ASC LIMIT 100`;
    }

    return new Promise((resolve, reject) => {
      sqliteDb.all(sql, params, (err, rows) => {
        if (err) return reject(err);
        const mapped = (rows || [])
          .map(formatMessage)
          .filter(m => !m.deletedByUsers.includes(uId));
        resolve(mapped);
      });
    });
  }
}

// Mark pending SENT messages as DELIVERED when recipient connects/joins
export async function markPendingMessagesDelivered(recipientId) {
  const rId = Number(recipientId);
  if (isPg) {
    const res = await pgPool.query(
      "UPDATE messages SET status = 'DELIVERED' WHERE recipient_id = $1 AND status = 'SENT' RETURNING *",
      [rId]
    );
    return res.rows.map(formatMessage);
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.all(
        "SELECT * FROM messages WHERE recipient_id = ? AND status = 'SENT'",
        [rId],
        (err, rows) => {
          if (err) return reject(err);
          if (!rows || rows.length === 0) return resolve([]);
          sqliteDb.run(
            "UPDATE messages SET status = 'DELIVERED' WHERE recipient_id = ? AND status = 'SENT'",
            [rId],
            (updateErr) => {
              if (updateErr) return reject(updateErr);
              resolve(rows.map(formatMessage).map(m => ({ ...m, status: 'DELIVERED' })));
            }
          );
        }
      );
    });
  }
}

// ----------------------------------------------------
// Admin Management Methods
// ----------------------------------------------------
export async function getAllUsersAdmin() {
  if (isPg) {
    const res = await pgPool.query(`
      SELECT a.id, a.username, a.display_name, a.avatar_url, a.is_admin, a.is_superuser, a.is_active, a.last_seen, a.created_at,
             COUNT(m.id)::int as message_count
      FROM accounts a
      LEFT JOIN messages m ON (m.sender_id = a.id)
      GROUP BY a.id, a.username, a.display_name, a.avatar_url, a.is_admin, a.is_superuser, a.is_active, a.last_seen, a.created_at
      ORDER BY a.id ASC
    `);
    return res.rows.map(r => ({
      ...formatUser(r),
      messageCount: Number(r.message_count || 0)
    }));
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.all(`
        SELECT a.id, a.username, a.display_name, a.avatar_url, a.is_admin, a.is_superuser, a.is_active, a.last_seen, a.created_at,
               COUNT(m.id) as message_count
        FROM accounts a
        LEFT JOIN messages m ON (m.sender_id = a.id)
        GROUP BY a.id, a.username, a.display_name, a.avatar_url, a.is_admin, a.is_superuser, a.is_active, a.last_seen, a.created_at
        ORDER BY a.id ASC
      `, (err, rows) => {
        if (err) return reject(err);
        resolve((rows || []).map(r => ({
          ...formatUser(r),
          messageCount: Number(r.message_count || 0)
        })));
      });
    });
  }
}

export async function updateUserStatusAdmin(userId, isActive) {
  const uId = Number(userId);
  if (isPg) {
    const res = await pgPool.query(
      'UPDATE accounts SET is_active = $1 WHERE id = $2 RETURNING *',
      [Boolean(isActive), uId]
    );
    return res.rows[0] ? formatUser(res.rows[0]) : null;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        'UPDATE accounts SET is_active = ? WHERE id = ?',
        [isActive ? 1 : 0, uId],
        function(err) {
          if (err) return reject(err);
          sqliteDb.get('SELECT * FROM accounts WHERE id = ?', [uId], (err2, row) => {
            if (err2) return reject(err2);
            resolve(row ? formatUser(row) : null);
          });
        }
      );
    });
  }
}

export async function resetUserPasswordAdmin(userId, newPasswordHash) {
  const uId = Number(userId);
  if (isPg) {
    const res = await pgPool.query(
      'UPDATE accounts SET password_hash = $1 WHERE id = $2 RETURNING *',
      [newPasswordHash, uId]
    );
    return res.rows[0] ? formatUser(res.rows[0]) : null;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        'UPDATE accounts SET password_hash = ? WHERE id = ?',
        [newPasswordHash, uId],
        function(err) {
          if (err) return reject(err);
          sqliteDb.get('SELECT * FROM accounts WHERE id = ?', [uId], (err2, row) => {
            if (err2) return reject(err2);
            resolve(row ? formatUser(row) : null);
          });
        }
      );
    });
  }
}

export async function getSystemStatsAdmin() {
  if (isPg) {
    const res = await pgPool.query(`
      SELECT 
        (SELECT COUNT(*)::int FROM accounts) as total_users,
        (SELECT COUNT(*)::int FROM messages) as total_messages,
        (SELECT COUNT(*)::int FROM messages WHERE status = 'READ' AND (seen_at IS NOT NULL OR read_at IS NOT NULL)) as seen_messages
    `);
    const row = res.rows[0] || {};
    return {
      totalUsers: Number(row.total_users || 0),
      totalMessages: Number(row.total_messages || 0),
      seenMessages: Number(row.seen_messages || 0)
    };
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.get(`
        SELECT 
          (SELECT COUNT(*) FROM accounts) as total_users,
          (SELECT COUNT(*) FROM messages) as total_messages,
          (SELECT COUNT(*) FROM messages WHERE status = 'READ' AND (seen_at IS NOT NULL OR read_at IS NOT NULL)) as seen_messages
      `, (err, row) => {
        if (err) return reject(err);
        const r = row || {};
        resolve({
          totalUsers: Number(r.total_users || 0),
          totalMessages: Number(r.total_messages || 0),
          seenMessages: Number(r.seen_messages || 0)
        });
      });
    });
  }
}

// ----------------------------------------------------
// Password Reset Workflow
// ----------------------------------------------------
export async function setUserResetToken(username, token, expiresAt) {
  const normalized = username.trim();
  const expiry = typeof expiresAt === 'number'
    ? new Date(Date.now() + expiresAt * 60 * 1000).toISOString()
    : (expiresAt instanceof Date ? expiresAt.toISOString() : expiresAt);

  if (isPg) {
    const res = await pgPool.query(
      'UPDATE accounts SET reset_token = $1, reset_token_expires = $2 WHERE LOWER(username) = LOWER($3) RETURNING *',
      [token, expiry, normalized]
    );
    return res.rows[0] ? formatUser(res.rows[0]) : null;
  } else {
    return new Promise((resolve, reject) => {
      sqliteDb.run(
        'UPDATE accounts SET reset_token = ?, reset_token_expires = ? WHERE LOWER(username) = LOWER(?)',
        [token, expiry, normalized],
        function(err) {
          if (err) return reject(err);
          sqliteDb.get('SELECT * FROM accounts WHERE LOWER(username) = LOWER(?)', [normalized], (err2, row) => {
            if (err2) return reject(err2);
            resolve(row ? formatUser(row) : null);
          });
        }
      );
    });
  }
}

export async function verifyAndResetPassword(username, token, newPasswordHash) {
  const normalized = username.trim();
  const user = await findUserByUsername(normalized);
  if (!user) return { success: false, error: 'User not found' };
  if (!user.resetToken || user.resetToken !== token) {
    return { success: false, error: 'Invalid or expired reset code' };
  }
  if (user.resetTokenExpires && new Date(user.resetTokenExpires).getTime() < Date.now()) {
    return { success: false, error: 'Reset code has expired. Please request a new one.' };
  }

  if (isPg) {
    await pgPool.query(
      'UPDATE accounts SET password_hash = $1, reset_token = NULL, reset_token_expires = NULL WHERE id = $2',
      [newPasswordHash, user.id]
    );
  } else {
    await new Promise((resolve, reject) => {
      sqliteDb.run(
        'UPDATE accounts SET password_hash = ?, reset_token = NULL, reset_token_expires = NULL WHERE id = ?',
        [newPasswordHash, user.id],
        (err) => {
          if (err) return reject(err);
          resolve();
        }
      );
    });
  }
  return { success: true, message: 'Password reset successfully' };
}



