#!/usr/bin/env bash
# Xuất dữ liệu ĐÃ CHE hằng đêm ra tệp CSV nén, để phân tích mà không đụng cơ sở dữ liệu thật (xem docs/HUONG-DAN-PHAN-TICH-DU-LIEU.md).
# Chạy bằng tài khoản chỉ-đọc analytics_ro: chỉ những cột đã được phân loại 'A' ở infra/analytics/setup.sql (không số điện thoại, tên, địa chỉ,
# mã Zalo, link, token, nội dung tin). Chạy ban đêm bằng cron, ngoài giờ gửi tin; nhẹ RAM (mỗi lần một bảng, nice 19).
#   ANALYTICS_DIR           thư mục đích (mặc định ~/adh-analytics); mỗi ngày một thư mục YYYY-MM-DD, `latest` trỏ vào ngày mới nhất
#   ANALYTICS_KEEP_DAYS     số ngày giữ (mặc định 30)
#   ANALYTICS_MIN_FREE_MB   dưới mức RAM trống này thì bỏ qua đêm nay (mặc định 150)
#   ANALYTICS_REMOTE_CMD    (tùy chọn) lệnh chép ra NGOÀI máy chủ, nhận đường dẫn thư mục ngày làm tham số cuối (ví dụ: rclone copy ... )
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=analytics-lib.sh
. "$HERE/analytics-lib.sh"

OUT_ROOT="${ANALYTICS_DIR:-$HOME/adh-analytics}"
KEEP_DAYS="${ANALYTICS_KEEP_DAYS:-30}"
MIN_FREE_MB="${ANALYTICS_MIN_FREE_MB:-150}"

free="$(free_mb)"
if [ "$free" -lt "$MIN_FREE_MB" ]; then
    echo "$(date '+%F %T') BỎ QUA: RAM còn trống ${free} MB, dưới ${MIN_FREE_MB} MB." >&2
    exit 0
fi

umask 077
cid="$(postgres_container)"
day="$(TZ=Asia/Ho_Chi_Minh date +%F)"
tmp="$OUT_ROOT/.tmp-$day"
final="$OUT_ROOT/$day"
rm -rf "$tmp"
mkdir -p "$tmp"
trap 'rm -rf "$tmp"' EXIT

# </dev/null: docker exec -i không được nuốt dòng của vòng lặp đọc bên dưới.
psql_ro() { nice -n 19 $DOCKER exec -i "$cid" psql -U analytics_ro -d crm -X -q -v ON_ERROR_STOP=1 "$@" </dev/null; }

# Danh sách bảng và cột lấy từ CHÍNH quyền của analytics_ro trong cơ sở dữ liệu (nguồn sự thật duy nhất), không từ tệp.
tables="$(psql_ro -t -A -F $'\t' -c "
    SELECT p.table_name, string_agg(DISTINCT quote_ident(p.column_name), ', ')
    FROM information_schema.column_privileges p
    WHERE p.grantee = 'analytics_ro' AND p.privilege_type = 'SELECT' AND p.table_schema = 'public'
    GROUP BY p.table_name ORDER BY p.table_name")"
[ -n "$tables" ] || { echo "LỖI: analytics_ro chưa có quyền đọc cột nào. Chạy infra/analytics-setup.sh trước." >&2; exit 1; }

{
    echo "ngay_xuat_vn: $(TZ=Asia/Ho_Chi_Minh date '+%F %T')"
    echo "luu_y: da che so dien thoai, ten, dia chi, ma Zalo, link, token, noi dung tin; khach thuoc so thu nam trong test_customer_ids.csv.gz"
} > "$tmp/MANIFEST.txt"

count=0
while IFS=$'\t' read -r table cols; do
    [ -n "$table" ] || continue
    psql_ro -c "COPY (SELECT $cols FROM public.\"$table\") TO STDOUT WITH (FORMAT csv, HEADER true)" | gzip -9 > "$tmp/$table.csv.gz"
    rows="$(( $(gzip -dc "$tmp/$table.csv.gz" | wc -l) - 1 ))"
    printf '%s\t%s dong (uoc luong)\n' "$table" "$rows" >> "$tmp/MANIFEST.txt"
    count=$((count + 1))
done <<< "$tables"

# Mã khách thuộc số thử (dữ liệu thử), để loại khỏi phân tích; chỉ lộ mã, không lộ số.
psql_ro -c "COPY (SELECT analytics_test_customer_ids() AS customer_id ORDER BY 1) TO STDOUT WITH (FORMAT csv, HEADER true)" | gzip -9 > "$tmp/test_customer_ids.csv.gz"

rm -rf "$final"
mv "$tmp" "$final"
trap - EXIT
ln -sfn "$day" "$OUT_ROOT/latest"
echo "$(date '+%F %T') Đã xuất $count bảng vào $final"

# Giữ ANALYTICS_KEEP_DAYS ngày gần nhất (chỉ xóa thư mục có tên dạng ngày).
find "$OUT_ROOT" -maxdepth 1 -type d -name '20??-??-??' -mtime +"$KEEP_DAYS" -exec rm -rf {} +

if [ -n "${ANALYTICS_REMOTE_CMD:-}" ]; then
    # shellcheck disable=SC2086
    $ANALYTICS_REMOTE_CMD "$final"
fi
