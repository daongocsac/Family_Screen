# Family Screen — Nhận tin nhắn từ điện thoại khi đang xem Ti vi

> **“Nhận tin nhắn từ điện thoại khi đang xem Ti vi”**

**Family Screen** là giải pháp nhắn tin gia đình miễn phí, giúp bố mẹ gửi lời nhắc, dặn dò hoặc hình ảnh (bài tập, lịch học, giờ đi ngủ…) từ **điện thoại qua 4G/Wi-Fi ở bất kỳ đâu** và hiển thị **toàn màn hình ngay trên TV ở nhà** — ngay cả khi con đang xem **YouTube, FPT Play** hay các ứng dụng giải trí khác.

Ứng dụng ra đời để giải quyết nhu cầu rất đời thường của nhiều gia đình: không cần gọi điện làm gián đoạn, không phải ra tận phòng khách nhắc nhở, con vẫn nhìn thấy lời nhắn rõ ràng trên màn hình TV — và bố mẹ còn biết được **con đã xem TV bao lâu** trong lần mở này, thậm chí có thể **hẹn tự động tắt TV** sau khi hết thông báo.

## Điểm nổi bật
- **Không phụ thuộc Google Play (CH Play) hay Firebase:** chạy mượt trên mọi dòng Android TV, Google TV, Android Box và đặc biệt là **TV Xiaomi bản nội địa Trung Quốc** (ví dụ `MiTV-MTEQ0`, Android 10).
- **Hiển thị toàn màn hình dễ đọc:** chữ lớn rõ từ xa, ảnh phóng to căn giữa, tự nổi bật viền vàng khi đánh dấu **Quan trọng**.
- **Đếm thời gian đã xem TV trong phiên:** ngay trên điện thoại luôn hiện rõ **Thời gian mở** (giờ:phút bắt đầu bật TV) và **Thời gian đã xem** tính đến hiện tại. Khi gửi tin, màn hình TV cũng hiện rõ dòng thời lượng ngay dưới tên người gửi (ví dụ: *Thời gian đã xem tivi lần này: 02 giờ 35 phút*), tự tính từ lúc bật TV và đặt lại khi TV nghỉ từ 2 phút trở lên.
- **Nhiều người cùng theo dõi chung 1 TV:** cả bố, mẹ (hoặc ông bà) đều kết nối song song được vào cùng 1 chiếc TV — không làm ngắt kết nối của máy đã ghép trước đó.
- **Chọn nhanh người gửi trên điện thoại:** có sẵn các nút **Bố**, **Mẹ**, **Bố mẹ** và **Tự gõ tên** — tự động ghi nhớ riêng trên từng máy cho lần gửi tiếp theo.
- **Tùy chọn "Tự động tắt tivi sau khi hết thông báo":** mặc định không tích và tự bỏ tích sau mỗi lần gửi để tránh bấm nhầm. Khi có tích, TV sẽ chờ hết giờ hiển thị rồi tự về màn hình chính để dừng YouTube/FPT Play và gửi lệnh tắt màn hình (chỉ khi thông báo tự hết giờ; bấm đóng sớm từ điện thoại thì TV không tắt).
- **Tự chọn thời gian hiển thị:** bố mẹ chọn trực tiếp trên điện thoại (`15 giây`, `30 giây`, `1 phút`, `3 phút`, `5 phút`), hết giờ tự tắt; không chặn nút Quay lại trên remote TV và có thể bấm **Đóng trên TV** từ xa bất cứ lúc nào.
- **Tự chạy nền & tự ẩn gọn gàng khi mới bật TV:** kết hợp kết nối thời gian thực (WebSocket) + tự kiểm tra tin mỗi 8 giây + cơ chế tự bật lại (`ServiceWatchdogReceiver`). Khi TV đã ghép nối và tự khởi chạy lúc mới bật (ví dụ qua **Clean TV**), app tự bật dịch vụ nền rồi quay về màn hình Home ngay lập tức.
- **An toàn quyền riêng tư:** dịch vụ **Trợ năng** dùng cho tính năng tắt TV được cấu hình tối giản nhất — **không đọc nội dung màn hình, không theo dõi phím bấm**.
- **Miễn phí 0 đồng & lưu kết nối vĩnh viễn:** tắt TV qua đêm, mất điện hay cập nhật code đều **không bị mất ghép nối**.

---

## Cách hệ thống hoạt động
- **GitHub:** nơi cất mã nguồn và (nếu có sẵn thư mục `.github/workflows/`) tự đóng gói file cài **APK** cho TV ở mục **Actions**.
- **Render (gói Free):** "bưu điện trung gian" giúp điện thoại gửi tin qua 4G tới TV đang dùng Wi-Fi ở nhà.
- **Neon (PostgreSQL Free):** "cuốn sổ danh bạ vĩnh viễn" giúp Render nhớ mãi điện thoại nào đã kết nối với TV nào, cùng lịch sử tin nhắn và ảnh.

> **⚠️ Quan trọng cho mỗi gia đình khi cài dùng:**
> Ứng dụng **không gắn sẵn máy chủ chung**. Mỗi gia đình **cần tự đăng ký tài khoản Render và Neon miễn phí của riêng mình** rồi dán đường link Render đó vào ứng dụng trên TV.
> - **Vì sao phải dùng riêng?** Cả Render và Neon đều miễn phí nhưng có **giới hạn dung lượng lưu trữ, băng thông và thời gian chạy mỗi tháng**. Nếu nhiều nhà dùng chung 1 máy chủ sẽ rất nhanh hết hạn mức, bị gián đoạn khi đang dùng, và dữ liệu tin nhắn/ảnh cũng nên để riêng tư cho từng nhà.
> - **Chỉ mất khoảng 10 phút làm 1 lần duy nhất**, sau đó dùng hoàn toàn miễn phí, ổn định lâu dài và hoàn toàn riêng tư cho gia đình bạn.

---

## Phần 1: Tự tạo kho lưu trữ (Neon) & máy chủ riêng (Render) cho gia đình bạn — *Chỉ làm 1 lần, 0 đồng*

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
1. **Cách 1 (qua GitHub Actions):** vào repository trên GitHub → mở tab **Actions** → chọn bản build mới nhất có dấu tick xanh → tải **`family-screen-tv-apk`**, giải nén lấy file **`app-debug.apk`**.
2. **Cách 2 (qua Android Studio):** nếu repo không hiện tab **Actions**, tải mã nguồn dạng ZIP về máy tính, mở bằng Android Studio và build file APK rồi cài lên TV qua USB hoặc Bugjaeger.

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

### 3. Bật quyền tắt TV tự động (tùy chọn — chỉ cần nếu dùng ô "Tự động tắt tivi")
- Mở **Family Screen** trên TV → **Cài đặt** → bấm **Mở cài đặt Trợ năng** → bật **Family Screen**.
- Nếu TV Xiaomi ẩn mục Trợ năng, có thể bật bằng Bugjaeger *(lưu ý: nếu TV đang bật sẵn dịch vụ Trợ năng khác như Clean TV, nên nối thêm bằng dấu `:` thay vì ghi đè)*:
  ```text
  settings put secure enabled_accessibility_services com.aistudio.familyscreen.tvkxmz/com.example.service.TvPowerAccessibilityService
  ```
  *(Bạn có thể kiểm tra các dịch vụ đang bật trước bằng lệnh `settings get secure enabled_accessibility_services`.)*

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

1. **Trên TV:** mở **Family Screen** → dán **đường link máy chủ Render riêng của gia đình bạn** (`https://<ten-dich-vu-cua-ban>.onrender.com`, ô mặc định để trống) → bấm **Lấy mã 6 số** (màn hình sẽ hiện mã 6 số kèm mã QR).
2. **Trên điện thoại bố mẹ:** quét mã QR (hoặc mở trực tiếp link Render bằng trình duyệt) → nhập tên người gửi + mã 6 số → bấm **Kết nối với tivi**. *(Có thể chọn "Thêm vào màn hình chính" để dùng như một app thật.)*
3. **Gửi tin:** chọn người gửi (**Bố / Mẹ / Bố mẹ / Tự gõ tên**), gõ lời nhắn (hoặc chọn câu nhắc nhanh), có thể chụp/chọn ảnh, chọn thời gian hiển thị (**15 giây / 30 giây / 1 phút / 3 phút / 5 phút**), tích **Quan trọng** nếu muốn viền vàng nổi bật hoặc tích **Tự động tắt tivi sau khi hết thông báo** khi muốn hẹn tắt → bấm **Gửi lên tivi**.
4. **Quản lý & kiểm tra nhanh:**
   - Ngay phía trên khung gửi tin trên điện thoại luôn hiển thị **Thời gian mở** (giờ:phút TV bắt đầu phiên xem) và **Thời gian đã xem** tính đến hiện tại.
   - Trong mục **Tin đã gửi gần đây** trên điện thoại, bạn có thể bấm **Đóng trên TV** từ xa, bấm **Xóa** từng tin hoặc **Xóa tất cả** (có hỏi xác nhận trước khi xóa).
   - Link `.../api/health`: thấy `"onlineTvs": 1` là TV đang bật & trực tuyến; `"0"` là TV đang tắt/ngủ (tin đã gửi sẽ tự hiện khi TV bật lại).

### Dùng chung cho cả Bố và Mẹ (nhiều điện thoại cùng theo dõi 1 TV)
- **Cách thêm điện thoại thứ 2:** Mở **Family Screen** trên TV → bấm **Lấy mã 6 số** để tạo một mã mới → mở đường link Render trên điện thoại thứ 2 (hoặc quét mã QR) rồi nhập mã mới đó. Máy thứ nhất **vẫn giữ kết nối bình thường**.
- **Theo dõi đồng bộ:** Cả hai máy đều thấy chung trạng thái **TV đang mở**, **Thời gian mở**, **Thời gian đã xem**, và cùng xem được danh sách **Tin đã gửi gần đây** (ghi rõ người gửi là *Bố* hay *Mẹ*).
- **Tự nhớ tên riêng từng máy:** Điện thoại bố chọn sẵn **Bố**, điện thoại mẹ chọn sẵn **Mẹ** — mỗi máy tự lưu lựa chọn riêng trên trình duyệt của mình.
- **Lưu ý nhỏ:** Nút **Xóa / Xóa tất cả** và **Đóng trên TV** sẽ áp dụng chung cho danh sách của chiếc TV đó trên cả hai máy.

---

## Lưu ý nhỏ khi sử dụng lâu dài
- **Render gói Free** sẽ tự tạm ngủ nếu TV tắt lâu không có truy cập; lần đầu mở lại mất khoảng **30–50 giây** để thức dậy, nhưng nhờ **Neon** nên **không bao giờ mất ghép nối** hay tin nhắn/ảnh.
- **Khi TV Xiaomi rút hẳn điện qua đêm:** một số bản ROM Xiaomi nội địa chặn ứng dụng tự chạy sau khi cắm lại điện. Nếu dùng trình khởi chạy hỗ trợ tự mở app khi bật TV (ví dụ **Clean TV**), hãy chọn **Family Screen** làm app tự khởi chạy — ứng dụng sẽ âm thầm kích hoạt kết nối nền rồi tự ẩn về màn hình Home để con chọn app xem bình thường mà **không cần nhập lại mã 6 số**.
- **Khi đồng bộ bản mới lên GitHub:** chỉ cần đẩy mã nguồn mới lên GitHub để **Render** tự cập nhật giao diện điện thoại & máy chủ; **Neon** không cần thao tác lại gì cả.
- **Khi cài đè bản APK mới:** nếu chữ ký APK thay đổi khiến TV không cho cài đè, hãy gỡ bản cũ, cài bản mới rồi chạy lại các lệnh Bugjaeger ở Phần 2 (nếu cần). Khi đã dùng ổn định thì không cần đụng tới Bugjaeger nữa.
