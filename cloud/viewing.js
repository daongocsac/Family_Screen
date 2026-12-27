// Ghi nhận các khoảng thời gian TV THỰC SỰ đang bật màn hình và tính tổng theo bộ lọc.
// Dữ liệu nằm trên đối tượng device: viewLog = [[bắtĐầuMs, kếtThúcMs], ...]

const GAP_MS = 75_000; // im lặng quá mức này thì coi như TV đã tắt
const KEEP_MS = 35 * 24 * 60 * 60 * 1000;
const SAVE_EVERY_MS = 20_000;

// screenOn: true | false khi TV báo rõ; undefined khi không kèm thông tin (dùng trạng thái đã biết).
// Trả về true nếu cần lưu xuống kho dữ liệu.
function recordHeartbeat(device, screenOn, now = Date.now()) {
  let dirty = false;
  if (typeof screenOn === "boolean") {
    dirty = !device.screenReports || device.screenOn !== screenOn;
    device.screenReports = true;
    device.screenOn = screenOn;
  }
  const on = device.screenOn !== false; // APK cũ không báo: coi kết nối = đang bật
  const log = device.viewLog || (device.viewLog = []);
  if (!device.viewTrackingSinceMs) device.viewTrackingSinceMs = now;

  const last = log[log.length - 1];
  const continuing = Boolean(device.viewOpen && last && now - last[1] <= GAP_MS);

  if (continuing) last[1] = Math.max(last[1], now);
  if (on && !continuing) {
    log.push([now, now]);
    device.viewOpen = true;
    dirty = true;
  }
  if (!on && device.viewOpen) {
    device.viewOpen = false;
    dirty = true;
  }

  while (log.length && log[0][1] < now - KEEP_MS) log.shift();

  if (dirty || now - (device.viewSavedAtMs || 0) >= SAVE_EVERY_MS) {
    device.viewSavedAtMs = now;
    return true;
  }
  return false;
}

// Tổng thời gian TV bật nằm trong [from, to). Không tự cộng quá tín hiệu cuối cùng của TV.
function computeStats(device, from, to, now = Date.now()) {
  const end = Math.min(to, now);
  let watchedMs = 0;
  for (const [a, b] of device?.viewLog || []) {
    watchedMs += Math.max(0, Math.min(b, end) - Math.max(a, from));
  }
  const log = device?.viewLog || [];
  const last = log[log.length - 1];
  const open = Boolean(device?.viewOpen && last && now - last[1] <= GAP_MS);
  return {
    from,
    to,
    watchedMs,
    onSinceMs: open ? last[0] : null,
    screenOff: device?.screenOn === false,
    screenAware: Boolean(device?.screenReports),
    trackingSinceMs: device?.viewTrackingSinceMs || null
  };
}

module.exports = { GAP_MS, recordHeartbeat, computeStats };
