# Checklist Kiểm Thử Thực Tế — Xiaomi TV `MITV_MTEQ0` (Android 10 CN ROM)

Package name: `com.aistudio.familyscreen.tvkxmz`

## 1. Kết nối ADB & cấp quyền hệ thống
```bash
adb connect <IP_CUA_TV>:5555
adb install -r app-debug.apk

# Cấp quyền hiển thị nổi (Overlay)
adb shell appops set com.aistudio.familyscreen.tvkxmz SYSTEM_ALERT_WINDOW allow

# Tắt giới hạn pin & cho phép chạy nền trên MIUI
adb shell dumpsys deviceidle whitelist +com.aistudio.familyscreen.tvkxmz
adb shell appops set com.aistudio.familyscreen.tvkxmz RUN_IN_BACKGROUND allow
adb shell appops set com.aistudio.familyscreen.tvkxmz RUN_ANY_IN_BACKGROUND allow
```

> Ngoài ra, hãy vào **Security Center / Cài đặt ứng dụng** trên TV Xiaomi để bật **Tự khởi động (Auto-start)** và chọn chính sách pin **Không giới hạn**.

## 2. Kiểm thử Giai đoạn 3 — Overlay trên YouTube
1. Mở **Family Screen → Kiểm thử PoC**.
2. Xác nhận `SYSTEM_ALERT_WINDOW` hiển thị **Đã cấp**.
3. Nhấn **Hẹn 10 giây** (bật kèm ảnh bài tập mẫu).
4. Bấm Home và mở **YouTube** (hoặc SmartTube / truyền hình).
5. Quan sát:
   - [ ] Thông báo nổi xuất hiện rõ chữ tiếng Việt + ảnh.
   - [ ] Remote vẫn điều khiển YouTube bình thường (không mất focus).
   - [ ] Tự biến mất mượt mà sau hết đếm ngược.
   - [ ] Không giật/đứng video.

## 3. Kiểm thử Giai đoạn 4 — WebSocket chạy nền (máy tính LAN)
Chạy nhanh server WebSocket thử nghiệm trên máy tính cùng Wi-Fi (cần Node.js):
```bash
npm install ws
node -e '
const { WebSocketServer } = require("ws");
const wss = new WebSocketServer({ port: 8080 });
wss.on("connection", (ws) => {
  console.log("TV connected!");
  setTimeout(() => ws.send(JSON.stringify({
    type: "MESSAGE_NEW",
    id: "lan-" + Date.now(),
    seq: 1,
    sender: "Mẹ",
    text: "Con ơi chuẩn bị ăn cơm tối nhé!",
    priority: "NORMAL"
  })), 3000);
});
console.log("WS ready on ws://0.0.0.0:8080");
'
```
Trên TV, nhập `ws://<IP_MAY_TINH>:8080` → **Kết nối** → thoát ra mở YouTube → chờ 3 giây xác nhận popup hiện lên!
