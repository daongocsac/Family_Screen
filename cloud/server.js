const crypto = require("crypto");
const express = require("express");
const fs = require("fs");
const http = require("http");
const multer = require("multer");
const path = require("path");
const { WebSocketServer, WebSocket } = require("ws");
const {
  UPLOADS_DIR,
  initStore,
  isPostgresEnabled,
  getState,
  saveState,
  saveStateNow,
  saveMediaBinary,
  readMediaBinary,
  deleteMediaItems,
  addAudit,
  randomToken,
  generatePinCode,
  cleanupExpired
} = require("./store");
const { recordHeartbeat, computeStats } = require("./viewing");

const PORT = Number(process.env.PORT || 3000);
const PUBLIC_BASE_URL = (process.env.PUBLIC_BASE_URL || "").replace(/\/+$/, "");
const MEDIA_SIGNING_SECRET = process.env.MEDIA_SIGNING_SECRET || crypto.randomBytes(32).toString("hex");
const MEDIA_RETENTION_DAYS = Number(process.env.MEDIA_RETENTION_DAYS || 14);
const MAX_MESSAGES_HISTORY = Number(process.env.MAX_MESSAGES_HISTORY || 500);
const ALLOWED_MIME = new Set(["image/jpeg", "image/png", "image/webp"]);
const EXT_BY_MIME = { "image/jpeg": ".jpg", "image/png": ".png", "image/webp": ".webp" };

if (!process.env.MEDIA_SIGNING_SECRET) {
  console.warn("[LƯU Ý] Chưa đặt MEDIA_SIGNING_SECRET — dùng khóa tạm thời cho phiên chạy này.");
}

const app = express();
app.use(express.json({ limit: "1mb" }));

// CORS headers for optional standalone Sender hosting
app.use((req, res, next) => {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
  res.setHeader("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS");
  if (req.method === "OPTIONS") return res.sendStatus(204);
  next();
});

// Track connected TV WebSockets: deviceId -> Set<WebSocket>
const tvSockets = new Map();
// Track pairing sockets waiting for confirmation: pairToken -> WebSocket
const pairingSockets = new Map();

function baseUrlFromReq(req) {
  if (PUBLIC_BASE_URL) return PUBLIC_BASE_URL;
  const proto = req.headers["x-forwarded-proto"] || req.protocol || "http";
  return `${proto}://${req.headers.host}`;
}

function extractBearer(req) {
  const auth = req.headers.authorization || "";
  if (auth.toLowerCase().startsWith("bearer ")) return auth.slice(7).trim();
  if (typeof req.query.token === "string") return req.query.token.trim();
  return "";
}

function findSender(token) {
  if (!token) return null;
  return getState().senders.find((s) => s.senderToken === token && !s.revoked) || null;
}

function findDevice(token) {
  if (!token) return null;
  return getState().devices.find((d) => d.deviceToken === token && !d.revoked) || null;
}

function signMediaUrl(baseUrl, mediaId, ttlSeconds = 600) {
  const exp = Math.floor(Date.now() / 1000) + ttlSeconds;
  const sig = crypto
    .createHmac("sha256", MEDIA_SIGNING_SECRET)
    .update(`${mediaId}:${exp}`)
    .digest("hex");
  return `${baseUrl}/api/media/${mediaId}?exp=${exp}&sig=${sig}`;
}

function verifyMediaSig(mediaId, expStr, sig) {
  const exp = Number(expStr);
  if (!Number.isFinite(exp) || exp < Math.floor(Date.now() / 1000)) return false;
  if (!sig) return false;
  const expected = crypto
    .createHmac("sha256", MEDIA_SIGNING_SECRET)
    .update(`${mediaId}:${exp}`)
    .digest("hex");
  try {
    return crypto.timingSafeEqual(Buffer.from(sig), Buffer.from(expected));
  } catch {
    return false;
  }
}

function clampDurationSeconds(raw) {
  const num = Number(raw);
  if (!Number.isFinite(num)) return 30;
  return Math.max(5, Math.min(3600, Math.round(num)));
}

function toWireMessage(msg, baseUrl) {
  return {
    type: "MESSAGE_NEW",
    id: msg.id,
    seq: msg.seq,
    sender: msg.senderName,
    text: msg.text,
    body: msg.text,
    imageUrl: msg.mediaId ? signMediaUrl(baseUrl, msg.mediaId, 900) : null,
    priority: msg.priority,
    durationSeconds: clampDurationSeconds(msg.durationSeconds),
    turnOffTvAfter: Boolean(msg.turnOffTvAfter),
    ts: msg.createdAtMs
  };
}

function sendToTv(deviceId, payload) {
  const set = tvSockets.get(deviceId);
  if (!set || set.size === 0) return 0;
  const raw = JSON.stringify(payload);
  let sent = 0;
  for (const ws of set) {
    if (ws.readyState === WebSocket.OPEN) {
      ws.send(raw);
      sent += 1;
    }
  }
  return sent;
}

// Configure safe multer upload
const storage = multer.diskStorage({
  destination: (_req, _file, cb) => cb(null, UPLOADS_DIR),
  filename: (_req, file, cb) => {
    const ext = EXT_BY_MIME[file.mimetype] || ".bin";
    cb(null, `${crypto.randomUUID()}${ext}`);
  }
});

const upload = multer({
  storage,
  limits: { fileSize: 5 * 1024 * 1024 },
  fileFilter: (_req, file, cb) => {
    if (!ALLOWED_MIME.has(file.mimetype)) {
      return cb(new Error("Chỉ hỗ trợ ảnh JPG, PNG hoặc WebP."));
    }
    cb(null, true);
  }
});

function isDeviceOnline(deviceId) {
  if ((tvSockets.get(deviceId)?.size || 0) > 0) return true;
  const dev = getState().devices.find((d) => d.deviceId === deviceId && !d.revoked);
  return Boolean(dev && Date.now() - (dev.lastSeenMs || 0) < 75_000);
}

function recordDeviceSessionStart(device, rawMs) {
  if (!device) return false;
  const ms = Number(rawMs);
  if (!Number.isFinite(ms) || ms < 1_577_836_800_000 || ms > Date.now() + 5 * 60_000) {
    return false;
  }
  const prev = Number(device.sessionStartedAtMs || 0);
  if (!prev || Math.abs(ms - prev) > 5_000) {
    device.sessionStartedAtMs = Math.round(ms);
    return true;
  }
  return false;
}

function getDeviceSessionStartedAtMs(deviceId) {
  const dev = getState().devices.find((d) => d.deviceId === deviceId && !d.revoked);
  const ms = Number(dev?.sessionStartedAtMs || 0);
  return Number.isFinite(ms) && ms > 0 ? ms : null;
}

// TV gửi screenOn dạng boolean (WebSocket) hoặc "1"/"0" (query)
function parseScreenOn(raw) {
  if (raw === true || raw === "1" || raw === "true") return true;
  if (raw === false || raw === "0" || raw === "false") return false;
  return undefined;
}

// ---- Thống kê thời gian xem ----
app.get("/api/view-stats", (req, res) => {
  const sender = findSender(extractBearer(req));
  if (!sender) return res.status(401).json({ error: "Chưa ghép nối với tivi." });
  const from = Number(req.query.from);
  const to = Number(req.query.to);
  if (!Number.isFinite(from) || !Number.isFinite(to) || to <= from) {
    return res.status(400).json({ error: "Khoảng thời gian không hợp lệ." });
  }
  const device = getState().devices.find((d) => d.deviceId === sender.deviceId && !d.revoked);
  res.json({ ...computeStats(device, from, to), tvOnline: isDeviceOnline(sender.deviceId) });
});

// ---- Health ----
app.get("/api/health", (_req, res) => {
  const state = getState();
  const activeDevices = state.devices.filter((d) => !d.revoked);
  const onlineTvs = activeDevices.filter((d) => isDeviceOnline(d.deviceId)).length;
  res.json({
    ok: true,
    onlineTvs,
    totalDevices: activeDevices.length,
    totalMessages: state.messages.length,
    storage: isPostgresEnabled() ? "postgres" : "file",
    ts: Date.now()
  });
});

// ---- Pairing ----
app.post("/api/pair/create", (req, res) => {
  cleanupExpired(MEDIA_RETENTION_DAYS);
  const state = getState();
  const deviceId = String(req.body?.deviceId || `TV-${crypto.randomUUID().slice(0, 8).toUpperCase()}`);
  const deviceName = String(req.body?.deviceName || "Tivi Phòng Khách").slice(0, 60);
  const deviceModel = String(req.body?.deviceModel || "Android TV").slice(0, 60);
  const pairCode = generatePinCode();
  const pairToken = randomToken(16);
  const expiresAtMs = Date.now() + 5 * 60 * 1000;

  state.pairSessions.push({
    pairCode,
    pairToken,
    deviceId,
    deviceName,
    deviceModel,
    expiresAtMs,
    claimedBy: null
  });
  saveState();
  addAudit("PAIR_CREATE", `Tạo mã ghép nối ${pairCode} cho ${deviceName} (${deviceId})`);

  const baseUrl = baseUrlFromReq(req);
  res.json({
    pairCode,
    pairToken,
    deviceId,
    expiresAtMs,
    pairUrl: `${baseUrl}/?code=${pairCode}`
  });
});

app.post("/api/pair/claim", (req, res) => {
  cleanupExpired(MEDIA_RETENTION_DAYS);
  const state = getState();
  const pairCode = String(req.body?.pairCode || "").trim();
  const senderName = String(req.body?.senderName || "Bố mẹ").trim().slice(0, 40) || "Bố mẹ";

  const session = state.pairSessions.find((p) => p.pairCode === pairCode);
  if (!session) {
    return res.status(404).json({ error: "Không tìm thấy mã ghép nối này. Hãy kiểm tra lại 6 số trên tivi." });
  }
  if (session.expiresAtMs < Date.now()) {
    return res.status(410).json({ error: "Mã ghép nối đã hết hạn. Hãy bấm lấy mã mới trên tivi." });
  }
  if (session.claimedBy) {
    return res.status(409).json({ error: "Mã này đã được dùng rồi. Hãy lấy mã mới trên tivi." });
  }

  let device = state.devices.find((d) => d.deviceId === session.deviceId);
  if (!device) {
    device = {
      deviceId: session.deviceId,
      deviceName: session.deviceName,
      deviceModel: session.deviceModel,
      deviceToken: randomToken(24),
      createdAtMs: Date.now(),
      lastSeenMs: Date.now(),
      revoked: false
    };
    state.devices.push(device);
  } else {
    device.deviceName = session.deviceName;
    device.revoked = false;
  }

  const senderId = `SND-${crypto.randomUUID().slice(0, 8).toUpperCase()}`;
  const senderToken = randomToken(24);
  state.senders.push({
    senderId,
    senderName,
    deviceId: device.deviceId,
    senderToken,
    createdAtMs: Date.now(),
    revoked: false
  });
  session.claimedBy = senderId;
  saveStateNow();
  addAudit("PAIR_CLAIM", `${senderName} đã ghép nối với ${device.deviceName}`);

  // Notify TV waiting on pairingSocket immediately
  const waitWs = pairingSockets.get(session.pairToken);
  if (waitWs && waitWs.readyState === WebSocket.OPEN) {
    waitWs.send(
      JSON.stringify({
        type: "PAIR_CONFIRMED",
        deviceId: device.deviceId,
        deviceToken: device.deviceToken
      })
    );
    pairingSockets.delete(session.pairToken);
  }

  res.json({
    senderId,
    senderName,
    senderToken,
    device: {
      deviceId: device.deviceId,
      deviceName: device.deviceName,
      deviceModel: device.deviceModel,
      online: isDeviceOnline(device.deviceId)
    }
  });
});

// HTTPS backup polling for TV pairing confirmation (in case WebSocket hiccups during pairing)
app.get("/api/pair/status", (req, res) => {
  const pairToken = String(req.query.pairToken || "").trim();
  if (!pairToken) return res.status(400).json({ error: "Thiếu pairToken" });
  const state = getState();
  const session = state.pairSessions.find((p) => p.pairToken === pairToken);
  if (!session) return res.status(404).json({ status: "EXPIRED" });
  if (session.claimedBy) {
    const device = state.devices.find((d) => d.deviceId === session.deviceId && !d.revoked);
    if (device) {
      return res.json({
        status: "CONFIRMED",
        deviceId: device.deviceId,
        deviceToken: device.deviceToken
      });
    }
  }
  if (session.expiresAtMs < Date.now()) {
    return res.json({ status: "EXPIRED" });
  }
  return res.json({ status: "WAITING" });
});

// ---- Media upload & signed download ----
app.post("/api/media", (req, res) => {
  const sender = findSender(extractBearer(req));
  if (!sender) return res.status(401).json({ error: "Chưa ghép nối với tivi." });

  upload.single("image")(req, res, async (err) => {
    if (err) {
      return res.status(400).json({ error: err.message || "Tải ảnh thất bại." });
    }
    if (!req.file) {
      return res.status(400).json({ error: "Bạn chưa chọn ảnh nào." });
    }
    try {
      const mediaId = path.parse(req.file.filename).name;
      const meta = {
        mediaId,
        filename: req.file.filename,
        mimeType: req.file.mimetype,
        sizeBytes: req.file.size,
        deviceId: sender.deviceId,
        createdAtMs: Date.now()
      };
      await saveMediaBinary(meta, req.file.path);
      addAudit("MEDIA_UPLOAD", `${sender.senderName} tải ảnh (${Math.round(req.file.size / 1024)}KB)`);
      res.json({
        mediaId,
        sizeBytes: req.file.size,
        previewUrl: signMediaUrl(baseUrlFromReq(req), mediaId, 900)
      });
    } catch (dbErr) {
      console.error("Lỗi lưu ảnh:", dbErr.message);
      res.status(500).json({ error: "Không lưu được ảnh trên máy chủ." });
    }
  });
});

app.get("/api/media/:mediaId", async (req, res) => {
  const { mediaId } = req.params;
  const { exp, sig } = req.query;
  const sender = findSender(extractBearer(req));
  const device = findDevice(extractBearer(req));
  const sigOk = verifyMediaSig(mediaId, exp, sig);
  if (!sigOk && !sender && !device) {
    return res.status(403).json({ error: "Đường dẫn ảnh đã hết hạn hoặc không hợp lệ." });
  }
  const item = getState().media.find((m) => m.mediaId === mediaId);
  if (!item) return res.status(404).json({ error: "Không tìm thấy ảnh." });
  try {
    const media = await readMediaBinary(item);
    if (!media) return res.status(404).json({ error: "Ảnh đã bị xóa." });
    res.setHeader("Content-Type", media.mimeType);
    res.setHeader("Cache-Control", "private, max-age=300");
    res.send(media.buffer);
  } catch (dbErr) {
    console.error("Lỗi đọc ảnh:", dbErr.message);
    res.status(500).json({ error: "Không tải được ảnh." });
  }
});

// ---- Messages ----
app.post("/api/messages", (req, res) => {
  const sender = findSender(extractBearer(req));
  if (!sender) return res.status(401).json({ error: "Chưa ghép nối với tivi." });

  const state = getState();
  const clientMsgId = String(req.body?.clientMsgId || crypto.randomUUID()).slice(0, 80);
  const text = String(req.body?.text || "").trim().slice(0, 500);
  const mediaId = req.body?.mediaId ? String(req.body.mediaId) : null;
  const priority = req.body?.priority === "IMPORTANT" ? "IMPORTANT" : "NORMAL";
  const durationSeconds = clampDurationSeconds(req.body?.durationSeconds);
  const turnOffTvAfter = Boolean(req.body?.turnOffTvAfter);
  const customSenderName = String(req.body?.senderName || "").trim().slice(0, 40);
  const effectiveSenderName = customSenderName || sender.senderName;

  if (!text && !mediaId) {
    return res.status(400).json({ error: "Hãy nhập tin nhắn hoặc chọn ảnh trước khi gửi." });
  }

  // Idempotency check
  const duplicate = state.messages.find(
    (m) => m.senderId === sender.senderId && m.clientMsgId === clientMsgId
  );
  if (duplicate) {
    return res.json({
      message: duplicate,
      deduplicated: true,
      tvOnline: isDeviceOnline(sender.deviceId)
    });
  }

  if (mediaId && !state.media.some((m) => m.mediaId === mediaId && m.deviceId === sender.deviceId)) {
    return res.status(400).json({ error: "Ảnh đính kèm không hợp lệ." });
  }

  state.lastSeq += 1;
  const msg = {
    id: `msg-${crypto.randomUUID().slice(0, 10)}`,
    seq: state.lastSeq,
    deviceId: sender.deviceId,
    senderId: sender.senderId,
    senderName: effectiveSenderName,
    clientMsgId,
    text: text || "Hình ảnh từ gia đình",
    mediaId,
    priority,
    durationSeconds,
    turnOffTvAfter,
    status: "QUEUED",
    createdAtMs: Date.now(),
    displayedAtMs: null
  };
  state.messages.unshift(msg);
  if (state.messages.length > MAX_MESSAGES_HISTORY) {
    state.messages.length = MAX_MESSAGES_HISTORY;
  }
  saveStateNow();

  const baseUrl = baseUrlFromReq(req);
  const pushedCount = sendToTv(sender.deviceId, toWireMessage(msg, baseUrl));
  if (pushedCount > 0) {
    msg.status = "SENT";
    saveState();
  }
  addAudit(
    "MESSAGE_NEW",
    `${effectiveSenderName} gửi tin #${msg.seq} (${durationSeconds}s${turnOffTvAfter ? ", tắt TV" : ""}, ${pushedCount > 0 ? "TV online" : "chờ TV mở lại"})`
  );

  res.status(201).json({
    message: {
      ...msg,
      imageUrl: msg.mediaId ? signMediaUrl(baseUrl, msg.mediaId, 900) : null
    },
    tvOnline: pushedCount > 0 || isDeviceOnline(sender.deviceId),
    tvSessionStartedAtMs: getDeviceSessionStartedAtMs(sender.deviceId)
  });
});

app.post("/api/messages/:id/ack", (req, res) => {
  const device = findDevice(extractBearer(req));
  if (!device) return res.status(401).json({ error: "Chưa xác thực tivi." });
  device.lastSeenMs = Date.now();
  recordHeartbeat(device, parseScreenOn(req.body?.screenOn));
  const msg = getState().messages.find(
    (m) => m.id === req.params.id && m.deviceId === device.deviceId
  );
  if (!msg) return res.status(404).json({ error: "Không tìm thấy tin nhắn." });
  msg.status = String(req.body?.state || "DISPLAYED");
  msg.displayedAtMs = Date.now();
  saveState();
  res.json({ ok: true });
});

app.post("/api/messages/:id/dismiss", (req, res) => {
  const sender = findSender(extractBearer(req));
  if (!sender) return res.status(401).json({ error: "Chưa ghép nối với tivi." });

  const msg = getState().messages.find(
    (m) => m.id === req.params.id && m.deviceId === sender.deviceId
  );
  if (!msg) return res.status(404).json({ error: "Không tìm thấy tin nhắn." });
  const sent = sendToTv(sender.deviceId, { type: "DISMISS", messageId: msg.id });
  res.json({ ok: true, tvOnline: sent > 0 || isDeviceOnline(sender.deviceId) });
});

app.delete("/api/messages/:id", (req, res) => {
  const sender = findSender(extractBearer(req));
  if (!sender) return res.status(401).json({ error: "Chưa ghép nối với tivi." });

  const state = getState();
  const idx = state.messages.findIndex(
    (m) => m.id === req.params.id && m.deviceId === sender.deviceId
  );
  if (idx === -1) return res.status(404).json({ error: "Không tìm thấy tin nhắn để xóa." });

  const [removed] = state.messages.splice(idx, 1);
  if (removed.mediaId) {
    deleteMediaItems([removed.mediaId], sender.deviceId);
  }
  saveStateNow();
  addAudit("MESSAGE_DELETE", `${sender.senderName} đã xóa tin #${removed.seq}`);
  res.json({ ok: true, deletedId: removed.id });
});

app.delete("/api/messages", (req, res) => {
  const sender = findSender(extractBearer(req));
  if (!sender) return res.status(401).json({ error: "Chưa ghép nối với tivi." });

  const state = getState();
  const removedMediaIds = [];
  const keep = [];
  let deletedCount = 0;
  for (const m of state.messages) {
    if (m.deviceId === sender.deviceId) {
      deletedCount += 1;
      if (m.mediaId) removedMediaIds.push(m.mediaId);
    } else {
      keep.push(m);
    }
  }
  state.messages = keep;
  if (removedMediaIds.length > 0) {
    deleteMediaItems(removedMediaIds, sender.deviceId);
  }
  saveStateNow();
  addAudit("MESSAGE_CLEAR_ALL", `${sender.senderName} đã xóa toàn bộ ${deletedCount} tin đã gửi`);
  res.json({ ok: true, deletedCount });
});

app.get("/api/messages", (req, res) => {
  const token = extractBearer(req);
  const sender = findSender(token);
  const device = findDevice(token);
  if (!sender && !device) return res.status(401).json({ error: "Chưa xác thực thiết bị." });

  if (device) {
    const now = Date.now();
    const prevSeen = Number(device.lastSeenMs || 0);
    const sessionChanged = recordDeviceSessionStart(device, req.query.sessionStartedAtMs);
    device.lastSeenMs = now;
    const viewChanged = recordHeartbeat(device, parseScreenOn(req.query.screenOn), now);
    if (viewChanged || sessionChanged || now - prevSeen > 25_000) {
      saveState();
    }
  }

  const deviceId = sender ? sender.deviceId : device.deviceId;
  const sinceSeq = Number(req.query.sinceSeq || 0);
  const baseUrl = baseUrlFromReq(req);

  let items = getState().messages.filter((m) => m.deviceId === deviceId && m.seq > sinceSeq);
  if (device && sinceSeq > 0) {
    items = items.slice().sort((a, b) => a.seq - b.seq);
  }
  items = items.slice(0, 100).map((m) => ({
    ...m,
    durationSeconds: clampDurationSeconds(m.durationSeconds),
    turnOffTvAfter: Boolean(m.turnOffTvAfter),
    imageUrl: m.mediaId ? signMediaUrl(baseUrl, m.mediaId, 900) : null
  }));

  res.json({
    messages: items,
    tvOnline: isDeviceOnline(deviceId),
    tvSessionStartedAtMs: getDeviceSessionStartedAtMs(deviceId)
  });
});

app.get("/api/audit", (req, res) => {
  const sender = findSender(extractBearer(req));
  const device = findDevice(extractBearer(req));
  if (!sender && !device) return res.status(401).json({ error: "Chưa xác thực thiết bị." });
  res.json({ entries: getState().audit.slice(0, 50) });
});

app.delete("/api/devices/:deviceId", (req, res) => {
  const token = extractBearer(req);
  const device = findDevice(token);
  const sender = findSender(token);
  const targetId = req.params.deviceId;
  if ((!device || device.deviceId !== targetId) && (!sender || sender.deviceId !== targetId)) {
    return res.status(403).json({ error: "Không có quyền hủy ghép nối thiết bị này." });
  }
  const state = getState();
  const target = state.devices.find((d) => d.deviceId === targetId);
  if (target) target.revoked = true;
  state.senders.forEach((s) => {
    if (s.deviceId === targetId) s.revoked = true;
  });
  saveState();
  const set = tvSockets.get(targetId);
  if (set) {
    for (const ws of set) ws.close(4001, "Đã hủy ghép nối");
    tvSockets.delete(targetId);
  }
  addAudit("DEVICE_REVOKED", `Đã hủy ghép nối ${targetId}`);
  res.json({ ok: true });
});

// Serve the Parent Sender PWA right from the same server (1 single service to run!)
const SENDER_DIR = path.join(__dirname, "..", "sender");
if (fs.existsSync(SENDER_DIR)) {
  app.use(express.static(SENDER_DIR));
  app.get("*", (req, res, next) => {
    if (req.path.startsWith("/api/")) return next();
    res.sendFile(path.join(SENDER_DIR, "index.html"));
  });
}

// ---- HTTP + WebSocket Server ----
const server = http.createServer(app);
const wss = new WebSocketServer({ server });

wss.on("connection", (ws, req) => {
  const url = new URL(req.url || "/", `http://${req.headers.host || "localhost"}`);
  const authHeader = req.headers.authorization || "";
  const token =
    (authHeader.toLowerCase().startsWith("bearer ") ? authHeader.slice(7).trim() : "") ||
    url.searchParams.get("token") ||
    "";
  const pairToken = url.searchParams.get("pairToken") || "";
  const proto = req.headers["x-forwarded-proto"] || "http";
  const reqBaseUrl = PUBLIC_BASE_URL || `${proto}://${req.headers.host || `localhost:${PORT}`}`;

  // Pairing standby socket (before TV receives deviceToken)
  if (pairToken) {
    const session = getState().pairSessions.find(
      (p) => p.pairToken === pairToken && p.expiresAtMs > Date.now()
    );
    if (!session) {
      ws.close(4004, "Mã ghép nối không tồn tại hoặc đã hết hạn");
      return;
    }
    pairingSockets.set(pairToken, ws);
    ws.isAlive = true;
    ws.on("pong", () => {
      ws.isAlive = true;
    });
    ws.on("close", () => {
      if (pairingSockets.get(pairToken) === ws) pairingSockets.delete(pairToken);
    });
    ws.send(JSON.stringify({ type: "PAIR_WAITING", pairCode: session.pairCode }));
    return;
  }

  // Authenticated TV socket
  const device = findDevice(token);
  if (!device) {
    ws.close(4001, "Chưa ghép nối hoặc token không hợp lệ");
    return;
  }

  device.lastSeenMs = Date.now();
  recordHeartbeat(device, parseScreenOn(url.searchParams.get("screenOn")));
  saveState();

  if (!tvSockets.has(device.deviceId)) tvSockets.set(device.deviceId, new Set());
  tvSockets.get(device.deviceId).add(ws);
  addAudit("TV_ONLINE", `${device.deviceName} đã kết nối`);

  ws.send(
    JSON.stringify({
      type: "AUTH_OK",
      deviceId: device.deviceId,
      latestSeq: getState().lastSeq
    })
  );

  ws.on("message", (buf) => {
    let data;
    try {
      data = JSON.parse(String(buf));
    } catch {
      return;
    }
    const type = String(data.type || "").toUpperCase();
    if (recordDeviceSessionStart(device, data.sessionStartedAtMs)) {
      device.lastSeenMs = Date.now();
      saveState();
    }
    // PING hoặc SCREEN_STATE có thể kèm { screenOn: true|false }
    if (recordHeartbeat(device, parseScreenOn(data.screenOn))) {
      device.lastSeenMs = Date.now();
      saveState();
    }
    if (type === "PING") {
      ws.send(JSON.stringify({ type: "PONG", ts: Date.now() }));
      return;
    }
    if (type === "SYNC_REQUEST") {
      const sinceSeq = Number(data.sinceSeq || 0);
      const missed = getState()
        .messages.filter((m) => m.deviceId === device.deviceId && m.seq > sinceSeq)
        .sort((a, b) => a.seq - b.seq)
        .slice(-30)
        .map((m) => ({
          id: m.id,
          seq: m.seq,
          sender: m.senderName,
          text: m.text,
          body: m.text,
          imageUrl: m.mediaId ? signMediaUrl(reqBaseUrl, m.mediaId, 900) : null,
          priority: m.priority,
          durationSeconds: clampDurationSeconds(m.durationSeconds),
          turnOffTvAfter: Boolean(m.turnOffTvAfter),
          createdAtMs: m.createdAtMs
        }));
      ws.send(JSON.stringify({ type: "SYNC_RESPONSE", messages: missed }));
      return;
    }
    if (type === "MESSAGE_ACK" && data.messageId) {
      const msg = getState().messages.find(
        (m) => m.id === data.messageId && m.deviceId === device.deviceId
      );
      if (msg) {
        msg.status = data.state || "DISPLAYED";
        msg.displayedAtMs = Date.now();
        saveState();
      }
    }
  });

  ws.isAlive = true;
  ws.on("pong", () => {
    ws.isAlive = true;
    const now = Date.now();
    const prevSeen = Number(device.lastSeenMs || 0);
    device.lastSeenMs = now;
    const viewChanged = recordHeartbeat(device, undefined, now);
    if (viewChanged || now - prevSeen > 25_000) {
      saveState();
    }
  });

  ws.on("close", () => {
    const set = tvSockets.get(device.deviceId);
    if (set) {
      set.delete(ws);
      if (set.size === 0) tvSockets.delete(device.deviceId);
    }
  });
});

// Evict dead/half-open TV sockets every 30s so parent phone status stays accurate
setInterval(() => {
  wss.clients.forEach((ws) => {
    if (ws.isAlive === false) {
      ws.terminate();
      return;
    }
    ws.isAlive = false;
    try {
      ws.ping();
    } catch (_) {}
  });
}, 30 * 1000);

// Cleanup expired pairing codes & old images hourly
setInterval(() => cleanupExpired(MEDIA_RETENTION_DAYS), 60 * 60 * 1000);

const os = require("os");

function listLanUrls(port) {
  const urls = [];
  const nets = os.networkInterfaces();
  for (const name of Object.keys(nets)) {
    for (const info of nets[name] || []) {
      if (info.family === "IPv4" && !info.internal) {
        urls.push(`http://${info.address}:${port}`);
      }
    }
  }
  return urls;
}

async function startServer() {
  try {
    await initStore();
  } catch (err) {
    console.error("[DB] Khởi tạo PostgreSQL thất bại, dừng server để kiểm tra DATABASE_URL:", err.message);
    process.exit(1);
  }
  server.listen(PORT, "0.0.0.0", () => {
    console.log("");
    console.log("==================================================");
    console.log("  Family Screen da san sang!");
    console.log(`  Che do luu tru       : ${isPostgresEnabled() ? "PostgreSQL (vinh vien)" : "File tam data/store.json"}`);
    console.log(`  Mo tren may tinh nay : http://localhost:${PORT}`);
    const lanUrls = listLanUrls(PORT);
    if (lanUrls.length > 0) {
      console.log("  Dung tren Tivi & Dien thoai (cung Wi-Fi):");
      lanUrls.forEach((u) => console.log(`    -> ${u}`));
    }
    console.log("  (Dung tat cua so nay khi dang dung thu)");
    console.log("==================================================");
    console.log("");
  });
}

startServer();

