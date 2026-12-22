# Family Screen — Gửi tin nhắn & ảnh từ điện thoại hiện đè lên Android TV (kể cả TV Xiaomi nội địa)

**Family Screen** là ứng dụng giúp bố mẹ gửi lời nhắc, tin nhắn hoặc ảnh chụp (bài tập, lịch học, lời dặn…) từ **điện thoại qua 4G/Wi-Fi ở bất kỳ đâu** và hiển thị **toàn màn hình ngay trên TV ở nhà** — kể cả khi con đang xem **YouTube, FPT Play** hay các ứng dụng giải trí khác.

## Điểm nổi bật
- **Không phụ thuộc Google Play (CH Play) hay Firebase:** chạy tốt trên mọi dòng Android TV, Google TV, Android Box và đặc biệt là **TV Xiaomi bản nội địa Trung Quốc** (ví dụ `MiTV-MTEQ0`, Android 10).
- **Hiển thị toàn màn hình rõ ràng:** chữ lớn dễ đọc từ xa, ảnh phóng to căn giữa, tự nổi bật viền vàng khi đánh dấu **Quan trọng**.
- **Tự chọn thời gian hiển thị:** bố mẹ chọn trực tiếp trên điện thoại (`15 giây`, `30 giây`, `1 phút`, `3 phút`, `5 phút`), hết giờ tự tắt; không chặn nút Quay lại trên remote TV và có thể bấm **Đóng trên TV** từ xa bất cứ lúc nào.
- **Tự chạy nền bền bỉ:** kết hợp kết nối thời gian thực (WebSocket) + tự kiểm tra tin mỗi 8 giây + cơ chế tự bật lại (`ServiceWatchdogReceiver`) khi bị TV dọn bộ nhớ.
- **Hoàn toàn miễn phí 0 đồng & lưu kết nối vĩnh viễn:** tắt TV qua đêm, mất điện hay cập nhật code đều **không bị mất ghép nối**.

---

## Cách hệ thống hoạt động
- **GitHub:** nơi cất mã nguồn và tự đóng gói file cài **APK** cho TV (trong mục **Actions**).
- **Render (gói Free):** "bưu điện trung gian" giúp điện thoại gửi tin qua 4G tới TV đang dùng Wi-Fi ở nhà.
- **Neon (PostgreSQL Free):** "cuốn sổ danh bạ vĩnh viễn" giúp Render nhớ mãi điện thoại nào đã kết nối với TV nào, cùng lịch sử tin nhắn và ảnh.

---

## Phần 1: Chuẩn bị kho lưu trữ vĩnh viễn (Neon) & máy chủ (Render) — *Chỉ làm 1 lần, 0 đồng*

### Bước 1: Tạo kho dữ liệu miễn phí tại Neon
1. Truy cập **https://neon.tech** → đăng nhập miễn phí bằng Google hoặc GitHub.
2. Nếu được hỏi *What are you building with?*, chọn **Node.js** hoặc bấm **Skip**.
3. Tạo project mới: đặt tên `family-screen`, chọn **Region: Singapore**, gói **Free** → bấm **Create project**.
4. Bấm nút **Connect** trong màn hình project → copy dòng kết nối bắt đầu bằng **`postgresql://...`** *(không copy chữ `psql '` ở đầu hay dấu nháy `'` ở cuối)*.

### Bước 2: Đưa code lên GitHub & chạy trên Render
1. Đưa mã nguồn lên repository **GitHub** của bạn (file `.github/workflows/build-apk.yml` sẽ tự build APK ở mục **Actions**).
2. Vào **https://dashboard.render.com** → chọn **New +** → **Blueprint** (hoặc **Web Service**) và kết nối tới repo GitHub vừa tạo (chọn gói **Free**).
3. Sau khi dịch vụ tạo xong, vào đúng dịch vụ **`family-screen`** → chọn mục **Environment** ở cột menu bên trái *(lưu ý: tắt Google Dịch tự động trên trình duyệt để không bị dịch sai tên biến!)*.
4. Bấm **Add Environment Variable**:
   - **Key:** `DATABASE_URL`
   - **Value:** dán dòng **`postgresql://...`** vừa lấy từ Neon.
5. Bấm **Save, rebuild, and deploy** và đợi khoảng 2–3 phút tới khi hiện **Live**.

### Bước 3: Kiểm tra máy chủ đã sẵn sàng chưa
Mở link `https://<ten-dich-vu-cua-ban>.onrender.com/api/health` trên điện thoại:
- Thấy **`"ok": true`** và **`"storage": "postgres"`** là máy chủ và Neon đã kết nối vĩnh viễn thành công!

*(Tùy chọn thử nội bộ trên máy tính Windows cùng Wi-Fi không cần Render/Neon: chạy file `cloud/CHAY-MAY-CHU.bat`.)*

---

## Phần 2: Cài đặt ứng dụng trên Android TV / Android Box

### 1. Tải và cài APK
1. Vào repository trên GitHub → mở tab **Actions** → chọn bản build mới nhất có dấu tick xanh.
2. Tải gói **`family-screen-tv-apk`**, giải nén lấy file **`app-debug.apk`** và chép vào USB (hoặc gửi qua ứng dụng truyền file/Bugjaeger) để cài lên TV.

### 2. Mở quyền hiển thị đè & chạy nền
- **Với đa số Android TV / Google TV / Android Box quốc tế** (Sony, TCL, Philips, FPT Box, Chromecast...):
  - **Không cần gõ câu lệnh nào.** Chỉ cần mở **Family Screen** → bấm **Bật cho phép ngay** → gạt bật quyền *Hiển thị trên ứng dụng khác*.
- **Với TV Xiaomi bản nội địa Trung Quốc** (bị hãng ẩn nút bật quyền trong Cài đặt):
  1. Bật **Gỡ lỗi USB / Gỡ lỗi mạng (ADB)** trong *Cài đặt TV → Tùy chọn nhà phát triển*.
  2. Cài ứng dụng **Bugjaeger** trên điện thoại Android (cùng Wi-Fi với TV), kết nối tới địa chỉ IP của TV.
  3. Mở tab gõ lệnh trên Bugjaeger, dán và gửi **từng dòng một** *(không dán kèm chữ `baymax:/ $`)*:
     ```text
     cmd appops set com.aistudio.familyscreen.tvkxmz SYSTEM_ALERT_WINDOW allow
     ```
     ```text
     dumpsys deviceidle whitelist +com.aistudio.familyscreen.tvkxmz
     ```
     ```text
     cmd appops set com.aistudio.familyscreen.tvkxmz RUN_IN_BACKGROUND allow
     ```
     ```text
     cmd appops set com.aistudio.familyscreen.tvkxmz RUN_ANY_IN_BACKGROUND allow
     ```
     ```text
     cmd appops set com.aistudio.familyscreen.tvkxmz WAKE_LOCK allow
     ```
  *(Nếu gõ từ máy tính qua ADB thay vì Bugjaeger, thêm `adb shell ` vào trước mỗi dòng.)*

  **Lệnh kiểm tra khi cần gỡ lỗi trên TV Xiaomi:**
  - Xem quyền đã bật đủ chưa:
    ```text
    cmd appops get com.aistudio.familyscreen.tvkxmz
    ```
  - Xem dịch vụ chạy nền có đang sống không (khi đang mở YouTube):
    ```text
    dumpsys activity services com.aistudio.familyscreen.tvkxmz
    ```

Xem thêm danh sách kiểm tra chi tiết cho TV Xiaomi tại `docs/xiaomi-tv-checklist.md`.

---

## Phần 3: Ghép nối & sử dụng hằng ngày

1. **Trên TV:** mở **Family Screen** → nhập địa chỉ máy chủ Render của bạn (`https://<ten-dich-vu-cua-ban>.onrender.com`) → bấm **Lấy mã 6 số** (màn hình sẽ hiện mã 6 số kèm mã QR).
2. **Trên điện thoại bố mẹ:** quét mã QR (hoặc mở trực tiếp link Render bằng trình duyệt) → nhập tên người gửi + mã 6 số → bấm **Kết nối với tivi**. *(Có thể chọn "Thêm vào màn hình chính" để dùng như một app thật.)*
3. **Gửi tin:** gõ lời nhắn (hoặc chọn câu nhắc nhanh), có thể chụp/chọn ảnh, chọn thời gian hiển thị (**15 giây / 30 giây / 1 phút / 3 phút / 5 phút**), tích **Quan trọng** nếu muốn viền vàng nổi bật → bấm **Gửi lên tivi**.
4. **Kiểm tra nhanh:**
   - Gửi xong có thể bấm **Đóng trên TV** từ xa bất cứ lúc nào.
   - Link `.../api/health`: thấy `"onlineTvs": 1` là TV đang bật & trực tuyến; `"0"` là TV đang tắt/ngủ (tin đã gửi sẽ tự hiện khi TV bật lại).

---

## Lưu ý nhỏ khi sử dụng lâu dài
- **Render gói Free** sẽ tự tạm ngủ nếu TV tắt lâu không có truy cập; lần đầu mở lại mất khoảng **30–50 giây** để thức dậy, nhưng nhờ **Neon** nên **không bao giờ mất ghép nối** hay tin nhắn/ảnh.
- **Khi TV Xiaomi rút hẳn điện qua đêm:** một số bản ROM Xiaomi nội địa chặn ứng dụng tự chạy sau khi cắm lại điện. Nếu TV có mục *Tự khởi chạy (Auto-start)* trong phần Quản lý TV thì bật cho **Family Screen**; nếu không, mỗi khi cắm lại điện chỉ cần mở app 1 lần rồi chuyển sang YouTube/FPT — **không cần nhập lại mã 6 số**.
- **Khi cài đè bản APK mới từ GitHub Actions:** vì GitHub Actions tạo chữ ký tạm mỗi lần build, có thể cần gỡ bản cũ trước khi cài bản mới và chạy lại các lệnh Bugjaeger ở Phần 2. Khi đã dùng ổn định thì không cần đụng tới Bugjaeger nữa.
