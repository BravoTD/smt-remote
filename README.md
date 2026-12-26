# SMT Remote

Ứng dụng Android điều khiển phát YouTube (không quảng cáo) lên **Shanling SMT1.3**
qua DLNA — player gốc của máy phát nên Eddict đồng bộ chuẩn.

Tính năng: tìm YouTube (NewPipeExtractor), phát/đẩy sang SMT1.3, hàng đợi,
đồng bộ now-playing (ảnh bìa/thời gian/seek), chỉnh âm lượng, chọn thiết bị.

## Build ra APK bằng GitHub Actions (không cần Android Studio)

1. Tạo một repository mới trên GitHub (Private cũng được).
2. Tải toàn bộ các file/thư mục này lên repo (giữ nguyên cấu trúc):
   trang repo → **Add file → Upload files** → kéo thả tất cả → **Commit**.
   (Nhớ upload cả thư mục `.github`, `gradle`, `app`, và các file `gradlew`,
   `settings.gradle.kts`, `build.gradle.kts`…)
3. Vào tab **Actions** → chọn workflow **Build APK** chạy xong (vài phút).
4. Mở lần chạy đó → kéo xuống mục **Artifacts** → tải **SMTRemote-debug-apk**.
   Giải nén ra file `app-debug.apk`.
5. Cài vào điện thoại (bật "cài từ nguồn không rõ"), hoặc qua ADB:
   `adb install app-debug.apk`

## Dùng
- Mở app, cùng Wi-Fi với SMT1.3 → app tự tìm thấy máy.
- Gõ tìm bài → chạm để phát (hoặc dấu + để thêm vào hàng đợi).
