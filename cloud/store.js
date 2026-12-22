const crypto = require("crypto");
const fs = require("fs");
const path = require("path");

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
    messages: [],     // { id, seq, deviceId, senderId, senderName, clientMsgId, text, mediaId, priority, status, createdAtMs, displayedAtMs }
    media: [],        // { mediaId, filename, mimeType, sizeBytes, deviceId, createdAtMs }
    audit: []         // { id, ts, type, detail }
  };
}

let state = loadState();

function loadState() {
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

function saveState() {
  const tmpPath = `${STORE_PATH}.tmp`;
  fs.writeFileSync(tmpPath, JSON.stringify(state, null, 2), "utf8");
  fs.renameSync(tmpPath, STORE_PATH);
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
      const fp = path.join(UPLOADS_DIR, item.filename);
      if (fs.existsSync(fp)) {
        try { fs.unlinkSync(fp); } catch (_) {}
      }
    } else {
      keepMedia.push(item);
    }
  }
  const changed = prevPairs !== state.pairSessions.length || keepMedia.length !== state.media.length;
  state.media = keepMedia;
  if (changed) saveState();
}

module.exports = {
  UPLOADS_DIR,
  getState: () => state,
  saveState,
  addAudit,
  randomToken,
  generatePinCode,
  cleanupExpired
};
