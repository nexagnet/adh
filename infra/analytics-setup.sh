#!/usr/bin/env bash
# Tạo hoặc cập nhật tài khoản Postgres CHỈ-ĐỌC `analytics_ro` dùng để phân tích dữ liệu (xem docs/HUONG-DAN-PHAN-TICH-DU-LIEU.md).
# Chạy lại bao nhiêu lần cũng được; nên chạy lại sau mỗi lần cập nhật thư mục infra (cột mới chỉ đọc được sau khi được phân loại trong analytics/setup.sql).
# Chỉ đọc/ghi cấp quyền trong cơ sở dữ liệu `crm` của dự án compose "adh"; không đụng gì khác trên máy.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=analytics-lib.sh
. "$HERE/analytics-lib.sh"

cid="$(postgres_container)"
echo "Cập nhật tài khoản analytics_ro trong container ${cid:0:12}..."
# Dùng tài khoản chủ (crm, siêu người dùng của container Postgres) qua ổ cắm cục bộ; không có mật khẩu nào đi qua đây.
$DOCKER exec -i "$cid" psql -U crm -d crm -X -q -v ON_ERROR_STOP=1 < "$HERE/analytics/setup.sql"
$DOCKER exec -i "$cid" psql -U crm -d crm -X -q -t -A -v ON_ERROR_STOP=1 -c "
SELECT 'Đã cấp quyền đọc ' || count(*) || ' cột của ' || count(DISTINCT table_name) || ' bảng cho analytics_ro.'
FROM information_schema.column_privileges WHERE grantee = 'analytics_ro' AND privilege_type = 'SELECT' AND table_schema = 'public'"
echo "Thử: $HERE/analytics-psql.sh \"SELECT count(*) FROM customer\""
