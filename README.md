# CBZ Splitter (Android)

Ứng dụng Android cắt file `.cbz` / `.zip` dung lượng lớn thành nhiều file `.cbz` nhỏ từ đầu truyện:
- Nếu truyện có cả `.jpg` và `.png`: gom hơn 1000 trang rồi dừng ở file `.png` kế tiếp (hết chương).
- Nếu không có `.jpg` (hoặc không có `.png`): cắt đúng 1000 trang mỗi phần.

## Cách build file `.apk` bằng GitHub Actions
1. Giải nén file `.zip` này và đẩy toàn bộ thư mục lên một repository GitHub mới.
2. Vào tab **Actions** trên GitHub -> chọn workflow **Build Android APK** -> bấm **Run workflow** (hoặc nó tự chạy khi bạn push).
3. Sau khi chạy xong (~2 phút), tải file **CBZSplitter-debug-apk** ở mục **Artifacts** để cài lên Android.
