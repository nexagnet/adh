#!/usr/bin/env bash
# Lưu log container ra tệp trên máy chủ để KHÔNG mất khi container bị tạo lại (mỗi lần cập nhật ảnh là log cũ biến mất theo container).
# Chạy bằng cron mỗi 10 phút, và deploy.sh gọi trước khi tạo lại container. Chỉ ĐỌC log (docker logs), không đổi container nào.
# Mỗi dòng log (kèm giờ UTC của Docker) được ghi vào tệp theo ngày: $ADH_LOG_DIR/<dự án>_<dịch vụ>-YYYY-MM-DD.log; tệp cũ hơn 1 ngày tự nén.
#   ADH_LOG_DIR        thư mục lưu (mặc định ~/adh-logs)
#   ADH_LOG_PROJECT    dự án compose (mặc định adh; cầu nối 2 ở MatBao là adh-zalo-bridge-2)
#   ADH_LOG_SERVICES   các dịch vụ cần lưu (mặc định "app zalo-bridge zalo-bridge-2"; dịch vụ không có thì bỏ qua)
#   ADH_LOG_KEEP_DAYS  số ngày giữ (mặc định 45)
#   ADH_LOG_MAX_MB     tổng dung lượng tối đa của thư mục; vượt thì xóa tệp cũ nhất (mặc định 500)
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# ADH_LOG_PROJECT đặt tên dự án compose; analytics-lib.sh đọc ADH_PROJECT nên chuyển giá trị sang đó (đặt cả hai thì ADH_LOG_PROJECT thắng).
[ -z "${ADH_LOG_PROJECT:-}" ] || export ADH_PROJECT="$ADH_LOG_PROJECT"
# shellcheck source=analytics-lib.sh
. "$HERE/analytics-lib.sh"

LOG_DIR="${ADH_LOG_DIR:-$HOME/adh-logs}"
SERVICES="${ADH_LOG_SERVICES:-app zalo-bridge zalo-bridge-2}"
KEEP_DAYS="${ADH_LOG_KEEP_DAYS:-45}"
MAX_MB="${ADH_LOG_MAX_MB:-500}"

umask 077
mkdir -p "$LOG_DIR/.state"
exec 9> "$LOG_DIR/.lock"
flock -w 120 9 || { echo "LỖI: một lần lưu log khác đang chạy quá lâu." >&2; exit 1; }

raw="$(mktemp)"
trap 'rm -f "$raw" "$raw.new"' EXIT
saved=0
for svc in $SERVICES; do
    for cid in $(compose_container "$svc" -a); do
        key="${ADH_PROJECT}_${svc}_${cid:0:12}"
        state="$LOG_DIR/.state/$key.last"
        last=""; since=()
        if [ -s "$state" ]; then
            last="$(cat "$state")"
            since=(--since "${last%% *}")
        fi
        # shellcheck disable=SC2086
        $DOCKER logs --timestamps ${since[@]+"${since[@]}"} "$cid" > "$raw" 2>&1 || true
        [ -s "$raw" ] || continue
        # Bỏ phần đã lưu: mọi dòng tới và gồm dòng cuối đã lưu; không thấy dòng đó thì giữ hết (thà trùng còn hơn mất).
        awk -v last="$last" -v dir="$LOG_DIR" -v prefix="${ADH_PROJECT}_${svc}" '
            BEGIN { found = (last == "") }
            found { d = substr($1, 1, 10); f = dir "/" prefix "-" d ".log"; print >> f; close(f); next }
            $0 == last { found = 1; next }
            { n++; buf[n] = $0 }
            END { if (!found) for (i = 1; i <= n; i++) { d = substr(buf[i], 1, 10); f = dir "/" prefix "-" d ".log"; print buf[i] >> f; close(f) } }
        ' "$raw"
        tail -n 1 "$raw" > "$raw.new"
        mv "$raw.new" "$state"
        saved=$((saved + 1))
    done
done

# Nén tệp cũ hơn 1 ngày, xóa tệp quá hạn, rồi giữ tổng dung lượng dưới MAX_MB.
find "$LOG_DIR" -maxdepth 1 -type f -name '*.log' -mtime +1 -exec gzip -f {} +
find "$LOG_DIR" -maxdepth 1 -type f \( -name '*.log' -o -name '*.log.gz' \) -mtime +"$KEEP_DAYS" -delete
find "$LOG_DIR/.state" -type f -mtime +"$KEEP_DAYS" -delete
while [ "$(du -sm "$LOG_DIR" | cut -f1)" -gt "$MAX_MB" ]; do
    oldest="$(find "$LOG_DIR" -maxdepth 1 -type f \( -name '*.log' -o -name '*.log.gz' \) -printf '%T@ %p\n' | sort -n | head -n1 | cut -d' ' -f2-)"
    [ -n "$oldest" ] || break
    rm -f "$oldest"
done
echo "$(date '+%F %T') Đã lưu log của $saved container vào $LOG_DIR"
