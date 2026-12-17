# Getout TV v2.0.0 (Android TV 4.4 KitKat+)

Ứng dụng xem trực tiếp bóng đá & thể thao tối ưu riêng cho **Android TV / TV Box 4.4 KitKat trở lên (`minSdk 19`)**, nhẹ RAM, điều khiển Remote D-Pad đầy đủ, nguồn kênh động từ GitHub và **tự động cập nhật OTA xác thực HTTPS + SHA-256**.

## Tính năng nổi bật (v2.0.0)
- **Player Pro cho Android TV**:
  - **Drawer chọn trận nhanh** (`Menu` / `Giữ OK`): mở danh sách trận đang LIVE ngay cạnh video để đổi trận tức thì không cần thoát.
  - **Đổi tỉ lệ khung hình** (`FIT` / `FILL` / `ZOOM`) và **chọn chất lượng tối đa** (`Tự động / 1080p / 720p / 480p / 360p`) lưu tự động.
  - **Smart Failover 5 phút**: ghi nhớ link lỗi để ưu tiên server khỏe hơn ngay từ đầu, kết hợp fallback HTTP/1.1 No-Proxy.
- **Lọc môn thể thao & Lịch sử xem**:
  - Bộ lọc nhanh `Tất cả`, `⚽ Bóng đá`, `🏀 Bóng rổ`, `🏐 Bóng chuyền`, `🎮 eSports`.
  - Mục **🕘 Xem gần đây** (10 trận gần nhất) + **⭐ Yêu thích** trong cùng 1 tab.
- **Nguồn kênh động & Cài đặt nâng cao**:
  - Tự tải cấu hình nguồn M3U từ [`sources.json`](https://raw.githubusercontent.com/caothuspam2010-design/GetoutTV-Android4.4/main/sources.json) trên GitHub (sửa nguồn không cần cài lại app) + hỗ trợ gắn thêm **link M3U cá nhân**.
  - Bảng Cài đặt tương tác: bật/tắt tự cập nhật, chọn chất lượng, tỉ lệ khung hình, xóa bộ nhớ đệm, xem thông số chẩn đoán hệ thống.
- **Bảo mật OTA chuẩn trên Android 4.4–14+**:
  - Xác thực chứng chỉ HTTPS chặt chẽ bằng Conscrypt BoringSSL + bộ 8 Root CA hiện đại tích hợp sẵn (`ISRG Root X1`, `Sectigo E46/R46`, `DigiCert G2`...) và kiểm tra **SHA-256** trước khi cài đặt APK.

## Tải file cài đặt (APK)
- Tải bản mới nhất tại mục [Releases](https://github.com/caothuspam2010-design/GetoutTV-Android4.4/releases/latest).

## Phát hành bản cập nhật mới (chỉ 1 lệnh)
```powershell
.\publish_release.ps1 -VersionCode 36 -VersionName "2.0.1-Android4.4" -Tag "v2.0.1" -Changelog "- Mô tả thay đổi mới"
```
Script tự chạy Unit Test, build APK ký chuẩn, tính mã **SHA-256** ghi vào `version.json`, đẩy lên GitHub và tạo GitHub Release kèm file `.apk`.
