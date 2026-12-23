# Sao lưu adh lên Cloudflare R2 và giám sát hằng giờ

Worker `adh-backup-gateway` (tài khoản Cloudflare của chủ dự án) làm ba việc:

1. **Nhận bản sao lưu** từ máy chủ Tencent qua `PUT /upload/<tên>` (cần token), ghi vào bucket R2 **riêng, không công khai** `adh-backup`. Chỉ nhận tên đúng dạng `adh-YYYYMMDD-HHMMSS.sql.gz.age` hoặc `hub-...` (hộp thư chung) và tệp phải bắt đầu bằng dấu hiệu của `age`: bản chưa mã hóa bị từ chối (HTTP 422). Không có đường nào đọc nội dung bản sao lưu qua mạng.
2. **Giám sát mỗi giờ** (phút 07): kiểm riêng từng dự án trong `PROJECTS`: báo khi bản sao lưu mới nhất cũ hơn `MAX_AGE_HOURS` (30 giờ), khi chưa có bản nào, hoặc khi trang đăng nhập của adh (`HEALTH_URL`) trả lỗi 5xx hay không kết nối được. Kết quả ghi ở `status/last.json` trong bucket; xem bằng `GET /status` (cần token). Cũng dọn bản quá 30 ngày nhưng luôn giữ ít nhất 5 bản mới nhất.
3. **Lưu trữ tin cũ của hộp thư:** hub tự xóa tin sau 90 ngày, nên Worker giữ bản sao lưu đầu tiên mỗi tháng của các dự án trong `MONTHLY_PROJECTS` thêm `MONTHLY_DAYS` ngày (365). Mỗi tin nằm trong ít nhất hai bản tháng. Muốn đọc tin cũ thì giải mã và phục hồi bản của tháng đó vào database tạm. Lệnh "Xóa dữ liệu khách" không tới được các bản đã mã hóa này; chúng tự hết hạn sau một năm.

Bucket `lo-*` là của dự án khác trong cùng tài khoản: **không đụng**.

## Cách chạy

- Máy chủ: `infra/.env` có `BACKUP_AGE_RECIPIENT` (khóa công khai age), `BACKUP_REMOTE_CMD=/home/dev/adh-chep-r2.sh` (bản chép của `infra/backup-to-r2.sh`, đặt ngoài repo để `git pull` không vướng), `R2_GATEWAY_URL`. Token tải lên nằm ở `~/.adh-r2-token` (chmod 600), cũng là bí mật `UPLOAD_TOKEN` của Worker. `backup.sh` mã hóa rồi gọi script đẩy; cron 03:17 và bản sao lưu trước mỗi lần deploy đều đi đường này.
- **Hộp thư chung (hub)** nằm cùng Postgres: đặt `BACKUP_EXTRA_DBS=hub` trong `infra/.env`. Triển khai Worker bản mới TRƯỚC (bản cũ từ chối tên `hub-`), rồi chạy `./backup.sh` một lần ngay để khỏi bị báo thiếu bản.
- **Khóa riêng age nằm ở PC chủ dự án** (`~\.adh-backup\adh-khoa-rieng.txt`), KHÔNG ở máy chủ. Mất khóa là mất khả năng đọc mọi bản trên R2: cất thêm ít nhất một bản ở nơi khác (không đưa vào repo).
- Cảnh báo: đặt `wrangler secret put ALERT_WEBHOOK_URL` (nhận POST văn bản thuần). Địa chỉ phải là `https://` đầy đủ, không qua chuyển hướng. Kênh không nhận (hoặc chưa đặt địa chỉ) thì Worker ghi `alertError` kèm mã HTTP vào `/status`, để `alertPending: true` và gửi lại ở lượt kiểm sau; xem thêm `wrangler tail`.

## Triển khai lại

```powershell
cd tools/cloudflare-backup
npm test
wrangler deploy
wrangler secret put UPLOAD_TOKEN   # chỉ khi đổi token; nhớ cập nhật ~/.adh-r2-token trên máy chủ
```

## Khôi phục từ R2 (làm định kỳ để chắc bản dùng được)

```powershell
wrangler r2 object get adh-backup/adh-YYYYMMDD-HHMMSS.sql.gz.age --file out.age --remote
age -d -i $HOME\.adh-backup\adh-khoa-rieng.txt -o out.sql.gz out.age
```

Rồi nạp bằng `infra/restore-test.sh` theo `docs/RUNBOOK.md` mục 5. Ngày 23/12/2026 đã thử tải một bản về PC, giải mã và kiểm: 71 bảng, dump kết thúc đầy đủ.
