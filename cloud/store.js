const crypto = require("crypto");
const fs = require("fs");
const path = require("path");
const { Pool } = require("pg");

const DATA_DIR = path.join(__dirname, "data");
const STORE_PATH = path.join(DATA_DIR, "store.json");
const UPLOADS_DIR = path.join(DATA_DIR, "uploads");

fs.mkdirSync(DATA_DIR, { recursive: true });
fs.mkdirSync(UPLOADS_DIR, { recursive: true });

function defaultState() {
  return {
    lastSeq: 0,
    devices: [],      // { deviceId, deviceName, deviceModel, deviceToken, createdAtMs, lastSeenMs, revoked }
    senders: [],      // { senderId, senderName, deviceId, senderToken, createdAtMs, revoked }
    pairSessions: [], // { pairCode, pairToken, deviceId, deviceName, deviceModel, expiresAtMs, claimedBy }
    messages: [],     // { id, seq, deviceId, senderId, senderName, clientMsgId, text, mediaId, priority, durationSeconds, status, createdAtMs, displayedAtMs }
    media: [],        // { mediaId, filename, mimeType, sizeBytes, deviceId, createdAtMs }
    audit: []         // { id, ts, type, detail }
  };
}

let state = defaultState();
let pool = null;
let pendingSaveTimer = null;
let saveInFlight = Promise.resolve();
let dirtySinceWrite = false;

function shouldUseSsl(dbUrl) {
  try {
    const parsed = new URL(dbUrl);
    const host = (parsed.hostname || "").toLowerCase();
    return host !== "localhost" && host !== "127.0.0.1" && host !== "::1";
  } catch {
    return true;
  }
}

function loadLocalState() {
  try {
    if (fs.existsSync(STORE_PATH)) {
      const raw = fs.readFileSync(STORE_PATH, "utf8");
      return { ...defaultState(), ...JSON.parse(raw) };
    }
  } catch (err) {
    console.error("Không đọc được store.json, tạo mới:", err.message);
  }
  return defaultState();
}

function writeLocalStateSync() {
  const tmpPath = `${STORE_PATH}.tmp`;
  fs.writeFileSync(tmpPath, JSON.stringify(state, null, 2), "utf8");
  fs.renameSync(tmpPath, STORE_PATH);
}

async function flushPostgresState() {
  if (!pool) return;
  const snapshot = JSON.stringify(state);
  dirtySinceWrite = false;
  saveInFlight = saveInFlight
    .then(() =>
      pool.query(
        `INSERT INTO family_state (id, data, updated_at)
         VALUES (1, $1::jsonb, NOW())
         ON CONFLICT (id) DO UPDATE SET data = EXCLUDED.data, updated_at = NOW()`,
        [snapshot]
      )
    )
    .catch((err) => {
      console.error("[DB] Lỗi lưu trạng thái lên PostgreSQL:", err.message);
      dirtySinceWrite = true;
    });
  return saveInFlight;
}

function saveState() {
  if (pool) {
    dirtySinceWrite = true;
    if (pendingSaveTimer) return;
    pendingSaveTimer = setTimeout(() => {
      pendingSaveTimer = null;
      if (dirtySinceWrite) {
        flushPostgresState();
      }
    }, 150);
    return;
  }
  writeLocalStateSync();
}

async function saveStateNow() {
  if (pool) {
    if (pendingSaveTimer) {
      clearTimeout(pendingSaveTimer);
      pendingSaveTimer = null;
    }
    return flushPostgresState();
  }
  writeLocalStateSync();
}

async function initStore() {
  const databaseUrl = (process.env.DATABASE_URL || "").trim();
  if (!databaseUrl) {
    state = loadLocalState();
    console.log("[DB] Không có DATABASE_URL — đang lưu cục bộ tại data/store.json");
    return false;
  }

  pool = new Pool({
    connectionString: databaseUrl,
    max: 5,
    idleTimeoutMillis: 30_000,
    connectionTimeoutMillis: 15_000,
    ssl: shouldUseSsl(databaseUrl) ? { rejectUnauthorized: false } : undefined
  });

  await pool.query(`
    CREATE TABLE IF NOT EXISTS family_state (
      id INTEGER PRIMARY KEY CHECK (id = 1),
      data JSONB NOT NULL,
      updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
    );
  `);
  await pool.query(`
    CREATE TABLE IF NOT EXISTS family_media (
      media_id TEXT PRIMARY KEY,
      mime_type TEXT NOT NULL,
      data BYTEA NOT NULL,
      size_bytes INTEGER NOT NULL,
      device_id TEXT NOT NULL,
      created_at_ms BIGINT NOT NULL
    );
  `);

  const res = await pool.query("SELECT data FROM family_state WHERE id = 1");
  if (res.rows.length > 0 && res.rows[0].data) {
    state = { ...defaultState(), ...res.rows[0].data };
    console.log(
      `[DB] Đã kết nối PostgreSQL — khôi phục ${state.devices.length} TV, ${state.senders.length} điện thoại, ${state.messages.length} tin nhắn.`
    );
  } else {
    state = defaultState();
    await flushPostgresState();
    console.log("[DB] Đã kết nối PostgreSQL và khởi tạo bảng dữ liệu mới.");
  }
  return true;
}

async function saveMediaBinary(meta, filePath) {
  if (pool) {
    const buffer = fs.readFileSync(filePath);
    await pool.query(
      `INSERT INTO family_media (media_id, mime_type, data, size_bytes, device_id, created_at_ms)
       VALUES ($1, $2, $3, $4, $5, $6)
       ON CONFLICT (media_id) DO NOTHING`,
      [meta.mediaId, meta.mimeType, buffer, buffer.length, meta.deviceId, meta.createdAtMs]
    );
    try { fs.unlinkSync(filePath); } catch (_) {}
  }
  state.media.push(meta);
  await saveStateNow();
}

async function readMediaBinary(item) {
  if (pool) {
    const res = await pool.query(
      "SELECT mime_type, data FROM family_media WHERE media_id = $1",
      [item.mediaId]
    );
    if (res.rows.length > 0) {
      return { mimeType: res.rows[0].mime_type, buffer: res.rows[0].data };
    }
    return null;
  }
  const fp = path.join(UPLOADS_DIR, item.filename);
  if (!fs.existsSync(fp)) return null;
  return { mimeType: item.mimeType, buffer: fs.readFileSync(fp) };
}

function addAudit(type, detail) {
  state.audit.unshift({
    id: crypto.randomUUID().slice(0, 8),
    ts: Date.now(),
    type,
    detail
  });
  if (state.audit.length > 300) state.audit.length = 300;
  saveState();
}

function randomToken(bytes = 24) {
  return crypto.randomBytes(bytes).toString("hex");
}

function generatePinCode() {
  for (let i = 0; i < 20; i++) {
    const code = String(crypto.randomInt(100000, 999999));
    const existing = state.pairSessions.find((p) => p.pairCode === code && p.expiresAtMs > Date.now() && !p.claimedBy);
    if (!existing) return code;
  }
  return String(Date.now()).slice(-6);
}

function cleanupExpired(retentionDays = 14) {
  const now = Date.now();
  const prevPairs = state.pairSessions.length;
  state.pairSessions = state.pairSessions.filter((p) => p.expiresAtMs > now - 60_000);

  const cutoff = now - retentionDays * 24 * 60 * 60 * 1000;
  const keepMedia = [];
  for (const item of state.media) {
    if (item.createdAtMs < cutoff) {
      if (!pool && item.filename) {
        const fp = path.join(UPLOADS_DIR, item.filename);
        if (fs.existsSync(fp)) {
          try { fs.unlinkSync(fp); } catch (_) {}
        }
      }
    } else {
      keepMedia.push(item);
    }
  }
  const changed = prevPairs !== state.pairSessions.length || keepMedia.length !== state.media.length;
  state.media = keepMedia;
  if (pool) {
    pool
      .query("DELETE FROM family_media WHERE created_at_ms < $1", [cutoff])
      .catch((err) => console.error("[DB] Lỗi dọn ảnh cũ:", err.message));
  }
  if (changed) saveState();
}

function deleteMediaItems(mediaIds, deviceId) {
  const uniqueIds = Array.from(new Set((mediaIds || []).filter(Boolean)));
  if (uniqueIds.length === 0) return;

  const referenced = new Set(
    state.messages.filter((m) => m.mediaId).map((m) => m.mediaId)
  );
  const toDelete = new Set(uniqueIds.filter((id) => !referenced.has(id)));
  if (toDelete.size === 0) return;

  const remaining = [];
  const deletedPgIds = [];
  for (const item of state.media) {
    if (toDelete.has(item.mediaId) && item.deviceId === deviceId) {
      if (!pool && item.filename) {
        const fp = path.join(UPLOADS_DIR, item.filename);
        if (fs.existsSync(fp)) {
          try { fs.unlinkSync(fp); } catch (_) {}
        }
      }
      deletedPgIds.push(item.mediaId);
    } else {
      remaining.push(item);
    }
  }
  state.media = remaining;
  if (pool && deletedPgIds.length > 0) {
    pool
      .query("DELETE FROM family_media WHERE media_id = ANY($1::text[]) AND device_id = $2", [
        deletedPgIds,
        deviceId
      ])
      .catch((err) => console.error("[DB] Lỗi xóa ảnh đính kèm:", err.message));
  }
}

module.exports = {
  UPLOADS_DIR,
  initStore,
  isPostgresEnabled: () => Boolean(pool),
  getState: () => state,
  saveState,
  saveStateNow,
  saveMediaBinary,
  readMediaBinary,
  deleteMediaItems,
  addAudit,
  randomToken,
  generatePinCode,
  cleanupExpired
};
