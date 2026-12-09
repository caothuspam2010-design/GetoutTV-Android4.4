# Getout TV (Android TV 4.4 KitKat+)

Ứng dụng xem trực tiếp bóng đá & thể thao tối ưu riêng cho **Android TV / TV Box 4.4 KitKat trở lên (`minSdk 19`)**, nhẹ RAM (`~62 MB`), hỗ trợ điều khiển Remote D-Pad đầy đủ và **tự động cập nhật OTA từ GitHub Releases**.

## Tính năng nổi bật (v1.7.1)
- **Tự động cập nhật từ GitHub**:
  - Tự kiểm tra `version.json` (và dự phòng jsDelivr / GitHub Releases API) ngay khi mở app; nếu có bản mới sẽ tự động tải APK có thanh tiến trình và mở trình cài đặt.
  - Có sẵn nút **Cập nhật** ngay trên thanh menu trên cùng và trong mục **Cài đặt** để kiểm tra thủ công bất cứ lúc nào.
- **Tương thích Android TV 4.4 KitKat (1GB RAM)**:
  - **Conscrypt BoringSSL (TLS 1.3/1.2)** + **SmartDNS (IPv4-first, DoH `1.1.1.1`/`8.8.8.8`, Anycast, HTTP/1.1 No-Proxy)**.
  - **Single DEX (`classes.dex`)**, ExoPlayer 2.17.1 + **FFmpeg Audio (AC3/E-AC3/DTS)**, giới hạn buffer tối đa 8MB, Glide `RGB_565`, giải phóng `MediaCodec` khi ẩn ứng dụng.
- **Giao diện Android TV thể thao hiện đại**:
  - 6 nút điều hướng gọn gàng (`Bóng đá`, `Trực tiếp`, `Yêu thích`, `Tìm kiếm`, `Cập nhật`, `Cài đặt`), thanh thông tin trận đang chọn, mục nổi bật `🔴 ĐANG TRỰC TIẾP`, OSD hiển thị độ phân giải (`1280×720 HD`) và giữ `OK` để đổi Server.

## Tải file cài đặt (APK)
- Tải bản mới nhất tại mục [Releases](https://github.com/caothuspam2010-design/GetoutTV-Android4.4/releases/latest).

## Phát hành bản cập nhật mới (để tất cả TV tự cập nhật)
```powershell
.\publish_release.ps1 -VersionCode 31 -VersionName "1.7.2-Android4.4" -Tag "v1.7.2" -Changelog "- Mô tả thay đổi mới"
```
Script sẽ tự động tăng phiên bản, build bản Release đã ký, cập nhật `version.json`, đẩy code lên GitHub và tạo Release kèm file `.apk`. Khi người dùng mở ứng dụng trên TV (hoặc bấm **Cập nhật**), app sẽ tự tải và cài đặt bản mới.
