# Night client – 1.21.5 build

Gradle/Loom project (Fabric, Mojang mappings, Java 21).

## Build qua GitHub
1. Tạo repo mới trên GitHub, upload toàn bộ thư mục này (giữ nguyên `.github/`).
2. Tab **Actions → Build jar → Run workflow** (hoặc push là tự chạy).
3. Xong: vào run đó, mục **Artifacts** → `night-1.21.5-jar`. Nếu lỗi, tải `build-log`.
4. Muốn có jar ở mục Releases: tạo tag `v1.0` rồi push.

## Trạng thái port
Code gốc được decompile từ bản MC 26.1.2. Phần chưa port xong xem `PORTING.md`.
