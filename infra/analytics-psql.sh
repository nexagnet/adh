#!/usr/bin/env bash
# Chạy MỘT câu truy vấn SQL bằng tài khoản chỉ-đọc `analytics_ro` (không đọc được số điện thoại, tên, địa chỉ, mã Zalo; không ghi được).
#   ./analytics-psql.sh "SELECT status, count(*) FROM invitation GROUP BY 1"
#   echo "SELECT ..." | ./analytics-psql.sh
#   ./analytics-psql.sh --csv "SELECT ..."        (xuất CSV thay vì bảng chữ)
# Từ chối: câu lệnh có dấu \ (lệnh \! của psql chạy được lệnh trong container), tham số kết nối khác, nhiều tham số.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=analytics-lib.sh
. "$HERE/analytics-lib.sh"

fmt=()
if [ "${1:-}" = "--csv" ]; then fmt=(--csv); shift; fi
if [ "$#" -gt 1 ]; then echo "LỖI: chỉ nhận MỘT tham số là câu SQL (đặt trong dấu nháy kép), hoặc đưa SQL qua stdin." >&2; exit 2; fi
if [ "$#" -eq 1 ]; then sql="$1"; else sql="$(cat)"; fi
[ -n "${sql//[[:space:]]/}" ] || { echo "LỖI: câu SQL rỗng." >&2; exit 2; }
case "$sql" in
    *\\*) echo "LỖI: câu SQL không được chứa dấu \\ (lệnh \\! của psql chạy được lệnh hệ thống). Dùng [[:digit:]] thay cho \\d trong biểu thức chính quy." >&2; exit 2 ;;
esac

cid="$(postgres_container)"
printf '%s\n' "$sql" | $DOCKER exec -i "$cid" psql -U analytics_ro -d crm -X -q -v ON_ERROR_STOP=1 -P pager=off ${fmt[@]+"${fmt[@]}"}
