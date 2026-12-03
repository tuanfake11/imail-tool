# Imail Tool

App Android nhỏ (Java, không dùng thư viện ngoài) để:

- Tạo hộp thư tạm `@imail.edu.vn` (random hoặc tên tự chọn)
- Xem danh sách mail, đọc nội dung
- **Tự bắt mã OTP / link xác minh** trong mail
- Chờ mail mới (poll 5 giây/lần, tối đa 180 giây)
- Bấm để copy OTP hoặc link

Toàn bộ giao tiếp là request thuần (Laravel + Livewire 3, `POST /livewire/update`),
không cần WebView, không cần trình duyệt.

## Tải APK

Vào mục **Releases** của repo này → tải `app-debug.apk` (bản build mới nhất, có sẵn ở tag `latest`).

APK là bản debug (tự ký bằng debug key) nên cài trực tiếp được, không cần Play Store.

## Build

Build chạy trên GitHub Actions (không cần cài Android SDK trên máy):

- Push lên nhánh `main` → tự build → đăng lên Releases.
- Hoặc vào tab **Actions** → *Build APK* → **Run workflow**.

Thủ công trên máy có JDK 17 + Android SDK:

```bash
gradle assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

## Lưu ý

- imail giới hạn **5 hộp thư/ngày/IP**.
- Dịch vụ không có mật khẩu: ai biết địa chỉ là đọc được thư → không dùng cho tài khoản quan trọng.
- App chỉ dùng cho mục đích cá nhân/học tập.