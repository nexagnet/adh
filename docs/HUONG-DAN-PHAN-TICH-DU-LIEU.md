# Phân tích dữ liệu Adh: log lâu dài, tài khoản chỉ-đọc, xuất dữ liệu đã che

Viết 29/11/2026. Mục tiêu: người dùng nhắn câu hỏi trong chat Claude, Claude trả lời bằng dữ liệu thật mà không ai phải chạy lệnh tay, và không đụng được số điện thoại hay thông tin cá nhân của khách.

## 1. Gồm những gì

| Việc | Tệp | Ghi chú |
|---|---|---|
| Lưu log lâu dài | `infra/log-archive.sh` | Chạy cron 10 phút một lần và `deploy.sh` gọi trước khi tạo lại container. Log vào `~/adh-logs/<dự án>_<dịch vụ>-NGÀY.log`, tệp cũ nén, giữ 45 ngày, tối đa 500 MB. Trước đây log mất mỗi lần cập nhật ảnh vì nó nằm trong container. |
| Xoay vòng log Docker | `x-logging` trong ba tệp `docker-compose.*.yml` | Mỗi container giữ tối đa 5 x 20 MB, để ổ đĩa không đầy. Có hiệu lực khi container được tạo lại. |
| Tài khoản chỉ-đọc | `infra/analytics/setup.sql`, `infra/analytics-setup.sh` | Vai trò `analytics_ro`: đọc theo từng cột, không ghi, tối đa 3 kết nối, truy vấn quá 20 giây bị hủy, không có mật khẩu (chỉ vào được qua ổ cắm cục bộ của container Postgres). |
| Hỏi dữ liệu | `infra/analytics-psql.sh "SELECT ..."` | Luôn dùng `analytics_ro`, từ chối câu có dấu `\` (lệnh `\!` của psql chạy được lệnh hệ thống). `--csv` để xuất CSV. |
| Xuất đêm | `infra/analytics-export.sh` | 03:40 mỗi đêm: mỗi bảng một tệp `.csv.gz` trong `~/adh-analytics/NGÀY/` (`latest` trỏ ngày mới nhất), giữ 30 ngày, bỏ qua nếu RAM trống dưới 150 MB. Có `test_customer_ids.csv.gz` liệt kê mã khách thuộc số thử. Móc `ANALYTICS_REMOTE_CMD` để chép ra ngoài máy chủ. |
| Cài một lần | `infra/analytics-install.sh` | Không có `--apply` thì chỉ hiện việc sẽ làm. |

## 2. Cái gì KHÔNG đọc được

Tất cả cột đánh dấu `X` trong `infra/analytics/setup.sql`: số điện thoại, tên, địa chỉ, mã vận đơn, mã đơn, mã Zalo, link nhóm, token lời mời, nội dung tin của khách và bản nháp trả lời, văn bản tự do (ghi chú, tóm tắt), bảng `app_setting`, `zalo_test_number`, `customer_note`, `suppression.phone_hash`. Còn lại (mã khách, tỉnh, trạng thái, mốc thời gian, mã lỗi Zalo, hạn mức, nhóm) đọc được. `last_error` của lời mời và `send_log.reason` đọc được vì chứa lý do lỗi (ví dụ "Không tìm thấy trên Zalo", mã Z223), không chứa số.

**Cột mới ở migration mặc định là KHÔNG đọc được** cho tới khi thêm một dòng vào `setup.sql`. `AnalyticsAccessTest` đỏ nếu quên, và còn thử trực tiếp rằng `analytics_ro` bị từ chối khi đọc `customer.phone`, ghi, hay đọc tệp máy chủ. Sau khi cập nhật thư mục `infra` trên máy chủ, chạy lại `infra/analytics-setup.sh`.

Không tạo view hay đối tượng phụ thuộc cột bảng nghiệp vụ: một migration sau này đổi cột sẽ bị chặn. Riêng hàm `analytics_test_customer_ids()` viết bằng chuỗi nên không tạo phụ thuộc.

## 3. Cài trên máy Tencent (người dùng `dev`), một lần

Phiên Claude trên máy chủ bị chặn sửa cấu hình, nên người dùng chạy (hoặc đồng ý cho phiên đó chạy) các lệnh sau. Không lệnh nào sửa `.env`, tạo lại container hay đụng dịch vụ khác.

```bash
cd ~/adh && git fetch origin && git merge --ff-only origin/main   # lấy thư mục infra mới (nếu chưa có)
cd infra
./analytics-install.sh            # chỉ hiện việc sẽ làm
./analytics-install.sh --apply    # làm thật: cấp quyền, lưu log lần đầu, xuất thử, thêm 2 dòng crontab
```

**Thứ tự quan trọng:** cài lưu log TRƯỚC khi tạo lại container (mỗi lần tạo lại, log cũ mất theo container). Tệp compose mới (xoay vòng log) chép lên máy chủ sau, rồi `./deploy.sh deploy` lần tới sẽ tạo lại container app và cầu nối với cấu hình log mới; `deploy.sh` đã tự lưu log trước bước đó.

Kiểm tra:

```bash
./analytics-psql.sh "SELECT status, count(*) FROM invitation GROUP BY 1 ORDER BY 2 DESC"
./analytics-psql.sh "SELECT phone FROM customer"      # phải báo permission denied
ls ~/adh-logs ~/adh-analytics/latest
```

Gỡ: xóa khối `adh-analytics` khỏi `crontab -e`; `DROP ROLE analytics_ro` sau `REVOKE ALL ... FROM analytics_ro` nếu muốn bỏ hẳn.

## 4. Cầu nối 2 (MatBao)

Chỉ đụng thư mục và container của cầu nối adh (`/home/deploy/adh-bridge2`); **không đụng legal-office**. Cầu nối chỉ cần lưu log (không có Postgres ở đó). Người dùng đăng nhập máy đó (user `deploy`, hoặc user `adh` như lần cài 30/11/2026 với thư mục `~/adh-bridge2-tools`) và chạy:

```bash
ADH_LOG_PROJECT=adh-zalo-bridge-2 ADH_LOG_SERVICES=zalo-bridge ADH_LOG_DIR=$HOME/adh-bridge2-logs \
  ./log-archive.sh      # chép log-archive.sh và analytics-lib.sh vào cùng một thư mục trước
# rồi thêm vào crontab của deploy:
# */10 * * * * ADH_LOG_PROJECT=adh-zalo-bridge-2 ADH_LOG_SERVICES=zalo-bridge ADH_LOG_DIR=$HOME/adh-bridge2-logs /đường/dẫn/log-archive.sh >> $HOME/adh-bridge2-logs/archive.log 2>&1
```

Tên dự án compose `adh-zalo-bridge-2` suy từ tên container `adh-zalo-bridge-2-zalo-bridge-1`; kiểm lại bằng `docker ps` trước khi chạy. Xoay vòng log Docker cho container này cần thêm khối `logging` vào compose của nó và tạo lại container: hỏi người dùng trước, sao lưu tệp compose trước.

## 5. Claude hỏi dữ liệu thế nào (phương án đã chọn 29/11)

Phiên Claude `adh-server` chạy trên máy Tencent. Khi người dùng hỏi trong chat dự án, Claude (điều phối hoặc thread) nhắn cho phiên đó yêu cầu chạy `infra/analytics-psql.sh "..."` hoặc đọc `~/adh-logs`, `~/adh-analytics/latest`, rồi trả lời bằng kết quả. Kết quả chỉ gồm cột đã che. Hạn chế: phụ thuộc phiên `adh-server` còn sống; chạy trên máy 2 GB nên chỉ truy vấn nhẹ (đã giới hạn 20 giây và 3 kết nối). Nâng cấp sau (chưa làm): bản sao ẩn danh đẩy lên Cloudflare làm connector, hoặc MCP chỉ-đọc ở máy khác.
