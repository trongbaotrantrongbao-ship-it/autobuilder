# PORTING.md – trạng thái

Nguồn: decompile từ MC 26.1.2 (Mojang names, Java 25). Đích: 1.21.5 (Java 21).

Đã làm: build.gradle (Loom, Mojang mappings), workflow GitHub, fabric.mod.json, accesswidener (rỗng).
Chưa làm / sẽ lỗi khi compile: các API render 26.1 không tồn tại ở 1.21.5
(`renderer.state.*`, `renderer.feature.*`, `renderer.rendertype.*`, GpuSampler, BindGroupLayout, Std140...).
Danh sách file bị ảnh hưởng: xem `HARD_FILES.txt`.
4 hàm decompile lỗi: xem `DECOMPILE_SUMMARY.txt`.
Cách làm: chạy workflow → tải `build-log` → sửa theo lỗi → lặp lại.
