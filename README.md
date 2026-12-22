# Family Screen — Hướng dẫn trọn bộ (dễ hiểu cho mọi nhà)

Bộ sản phẩm gồm **3 phần** đã được làm sẵn hết:
1. **`app/`** — Ứng dụng cài trên **Tivi Xiaomi**.
2. **`cloud/`** — "Bưu điện chuyển tin" chạy 1 chỗ duy nhất (đã tự phục vụ luôn trang gửi tin cho điện thoại!).
3. **`sender/`** — Trang web **gửi tin & ảnh bài tập** mở trực tiếp trên điện thoại bố mẹ (không cần cài APK).

---

## Phần 1: Cài lên tivi Xiaomi (chỉ 2 bước)
1. Cài file APK lên tivi.
2. Mở ứng dụng **Family Screen** → tab **Thử ngay**:
   - Bấm **Bật cho phép ngay**.
   - Bấm **Thử sau 10 giây** rồi mở YouTube xem tin nhắn mẫu có hiện lên không.
   *(Nếu tivi ẩn nút bật quyền, mở mục **Cài đặt → Kết nối điện thoại & hỗ trợ kỹ thuật** để chép 4 dòng lệnh đưa người biết máy tính chạy giúp 1 lần).*

## Phần 2: Bật "bưu điện chuyển tin" (trên máy tính hoặc VPS)
Cách dễ nhất (nếu có máy tính cài sẵn Node.js):
```bash
cd cloud
npm install
npm start
```
Hoặc nếu dùng Docker:
```bash
cd cloud
cp .env.example .env
docker compose up -d --build
```
Khi chạy xong, màn hình sẽ báo địa chỉ dạng `http://192.168.1.10:3000` (hoặc tên miền `https://...` nếu đưa lên Internet).

## Phần 3: Nối tivi với điện thoại (1 lần duy nhất)
1. Trên **tivi**: vào **Cài đặt → Kết nối điện thoại & hỗ trợ kỹ thuật** → nhập địa chỉ máy chủ ở Phần 2 → bấm **Lấy mã 6 số để kết nối điện thoại**.
2. Trên **điện thoại bố mẹ**: mở trình duyệt truy cập đúng địa chỉ đó (hoặc quét mã QR trên tivi) → nhập **6 số hiện trên tivi** → bấm **Kết nối với tivi**.
3. Xong! Từ giờ bố mẹ chỉ cần gõ tin, chọn câu nhắc nhanh hoặc chụp ảnh bài tập rồi bấm **Gửi lên tivi** — tivi đang mở YouTube vẫn hiện thông báo ngay!
