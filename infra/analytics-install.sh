#!/usr/bin/env bash
# Cài MỘT LẦN trên máy chủ Adh (người dùng `dev`): tài khoản Postgres chỉ-đọc, lưu log lâu dài, xuất dữ liệu đã che hằng đêm.
#   ./analytics-install.sh            chỉ HIỆN việc sẽ làm (không đổi gì)
#   ./analytics-install.sh --apply    làm thật: chạy analytics-setup.sh, lưu log lần đầu, xuất thử một lần, thêm 2 dòng vào crontab của người dùng này
# Không sửa .env, không tạo lại container, không đụng dịch vụ nào khác. Gỡ: xóa khối "adh-analytics" khỏi `crontab -e`; xóa thư mục ~/adh-logs, ~/adh-analytics nếu muốn.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MARK_BEGIN="# adh-analytics begin (infra/analytics-install.sh)"
MARK_END="# adh-analytics end"
LOG_DIR="${ADH_LOG_DIR:-$HOME/adh-logs}"
OUT_DIR="${ANALYTICS_DIR:-$HOME/adh-analytics}"

block="$MARK_BEGIN
*/10 * * * * $HERE/log-archive.sh >> $LOG_DIR/archive.log 2>&1
40 3 * * * $HERE/analytics-export.sh >> $OUT_DIR/export.log 2>&1
$MARK_END"

if [ "${1:-}" != "--apply" ]; then
    cat <<MSG
Sẽ làm (chưa làm gì; thêm --apply để làm thật):
  1. $HERE/analytics-setup.sh      tạo tài khoản Postgres chỉ-đọc analytics_ro (đã che cột cá nhân)
  2. $HERE/log-archive.sh          lưu log hiện có của app và cầu nối vào $LOG_DIR
  3. $HERE/analytics-export.sh     xuất thử dữ liệu đã che vào $OUT_DIR
  4. thêm vào crontab của $(id -un):
$block
MSG
    exit 0
fi

mkdir -p "$LOG_DIR" "$OUT_DIR"
"$HERE/analytics-setup.sh"
"$HERE/log-archive.sh"
"$HERE/analytics-export.sh"

current="$(crontab -l 2>/dev/null || true)"
if printf '%s\n' "$current" | grep -qF "$MARK_BEGIN"; then
    echo "Crontab đã có khối adh-analytics, giữ nguyên."
else
    printf '%s\n%s\n' "$current" "$block" | sed '/./,$!d' | crontab -
    echo "Đã thêm 2 dòng vào crontab."
fi
echo "XONG. Log: $LOG_DIR   Dữ liệu xuất: $OUT_DIR/latest   Hỏi dữ liệu: $HERE/analytics-psql.sh \"SELECT ...\""
