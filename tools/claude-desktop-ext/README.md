# Tiện ích "Số liệu adh" cho Claude Desktop

Cho Claude trên máy của chủ dự án đọc số tổng của adh qua `/api/ro/v1` (phạm vi: ghi chú 23/12/2026 trong `docs/PHAM-VI.md`). Bốn công cụ, chỉ GET,
không có tên, số điện thoại hay địa chỉ khách. Mã truy cập do Claude Desktop giữ trong ô cài đặt đánh dấu là bí mật, không nằm trong tệp cài.

## Cài

1. Máy chủ adh phải bật `APP_ASSISTANT_ENABLED=true` (mặc định tắt).
2. Vào adh, menu Khác, mục "Trợ lý Claude trên PC", bấm tạo mã và chép lại. Mã chỉ hiện một lần.
3. Trong Claude Desktop: Settings, mục Desktop app, Extensions, Manage, Advanced settings, Install Extension, chọn `adh-tro-ly.mcpb`.
4. Dán mã vào ô "Mã truy cập" rồi bật tiện ích.
5. Hỏi thử: "Tuần này adh thế nào?"

Gỡ quyền: bấm thu hồi ở cùng trang trong adh, mã hết tác dụng ngay.

## Sửa và đóng gói

```
npm ci
npm test
npm run pack    # ra dist/adh-tro-ly.mcpb
```

Thêm công cụ thì sửa `src/adh.mjs` và `manifest.json` cùng lúc (có test so khớp). CI chưa chạy test của thư mục này.
