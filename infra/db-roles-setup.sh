#!/usr/bin/env bash
# Tạo hoặc cập nhật tài khoản Postgres của ỨNG DỤNG `adh_app` (ít quyền) và đặt mật khẩu cho nó. Xem infra/db/roles.sql và docs/RUNBOOK.md mục B.5d.
#   ./db-roles-setup.sh --init     LẦN ĐẦU: tạo mật khẩu ngẫu nhiên, tạo tài khoản, rồi ghi DB_APP_USER và DB_APP_PASSWORD vào infra/.env (mật khẩu không in ra)
#   ./db-roles-setup.sh            cập nhật quyền/mật khẩu của tài khoản (cần DB_APP_USER=adh_app và DB_APP_PASSWORD trong infra/.env)
#   ./db-roles-setup.sh --check    CHỈ ĐỌC: hiện tài khoản, quyền và số kết nối đang dùng; không đổi gì
# Chạy lại bao nhiêu lần cũng được. Việc này KHÔNG đổi ứng dụng sang tài khoản mới: ứng dụng chỉ đổi khi đặt DB_APP_USER trong .env rồi tạo lại container app.
# Mật khẩu chỉ đi qua stdin vào psql (không nằm trên dòng lệnh, không in ra, không vào log); .env được đọc từng dòng, không nạp như mã.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=analytics-lib.sh
. "$HERE/analytics-lib.sh"

mode="${1:-apply}"
[ "$mode" = "--check" ] && mode=check
[ "$mode" = "--init" ] && mode=init
{ [ "$mode" = apply ] || [ "$mode" = check ] || [ "$mode" = init ]; } || { echo "Dùng: $0 [--init|--check]" >&2; exit 2; }
[ "$#" -le 1 ] || { echo "Dùng: $0 [--init|--check]" >&2; exit 2; }

cid="$(postgres_container)"
psql_owner() { $DOCKER exec -i "$cid" psql -U crm -d crm -X -q -v ON_ERROR_STOP=1 "$@"; }

if [ "$mode" = check ]; then
    echo "Tài khoản (không có mật khẩu trong kết quả):"
    psql_owner -P pager=off -c "SELECT rolname, rolsuper AS sieu_nguoi_dung, rolcanlogin AS dang_nhap_duoc, rolconnlimit AS gioi_han_ket_noi
                                FROM pg_roles WHERE rolname IN ('crm', 'adh_app', 'analytics_ro') ORDER BY rolname" </dev/null
    echo "Kết nối đang mở theo tài khoản (max_connections=$(psql_owner -t -A -c 'SHOW max_connections' </dev/null)):"
    psql_owner -P pager=off -c "SELECT usename AS tai_khoan, count(*) AS so_ket_noi FROM pg_stat_activity WHERE datname = 'crm' GROUP BY 1 ORDER BY 1" </dev/null
    echo "adh_app có quyền gì (số bảng được đọc ghi, có quyền tạo bảng hay không):"
    # Đếm qua pg_class theo mã bảng: tra theo tên thì Postgres có thể kiểm cả bảng hệ thống ngoài schema public và báo lỗi.
    # Mỗi quyền một điều kiện, vì danh sách "SELECT, INSERT" chỉ đòi có MỘT trong các quyền đó.
    if [ "$(psql_owner -t -A -c "SELECT count(*) FROM pg_roles WHERE rolname = 'adh_app'" </dev/null)" = 0 ]; then
        echo "(chưa có tài khoản adh_app)"
    else
        psql_owner -P pager=off -t -A -c "SELECT count(*) || ' bảng có đủ SELECT/INSERT/UPDATE/DELETE; được tạo bảng trong public: ' || has_schema_privilege('adh_app', 'public', 'CREATE')
                                          FROM pg_class c WHERE c.relnamespace = 'public'::regnamespace AND c.relkind IN ('r', 'p') AND c.relname <> 'flyway_schema_history'
                                           AND has_table_privilege('adh_app', c.oid, 'SELECT') AND has_table_privilege('adh_app', c.oid, 'INSERT')
                                           AND has_table_privilege('adh_app', c.oid, 'UPDATE') AND has_table_privilege('adh_app', c.oid, 'DELETE')" </dev/null
    fi
    exit 0
fi

ENVF="$HERE/.env"
read_env() { grep -E "^$1=" "$ENVF" 2>/dev/null | tail -n1 | cut -d= -f2- | tr -d '\r' | sed -e 's/^"//' -e 's/"$//' -e "s/^'//" -e "s/'\$//" || true; }

if [ "$mode" = init ]; then
    [ -f "$ENVF" ] || { echo "LỖI: thiếu $ENVF" >&2; exit 1; }
    if grep -qE '^[[:space:]]*(DB_APP_USER|DB_APP_PASSWORD)=' "$ENVF"; then
        echo "LỖI: $ENVF đã có DB_APP_USER hoặc DB_APP_PASSWORD. Không ghi đè. Muốn cập nhật quyền thì chạy không tham số." >&2; exit 1
    fi
    command -v openssl >/dev/null || { echo "LỖI: máy chưa có openssl để tạo mật khẩu." >&2; exit 1; }
    pw="$(openssl rand -hex 24)"
else
    # Đọc từ .env (lấy dòng cuối, bỏ dấu nháy và ký tự xuống dòng kiểu Windows). Không in ra.
    pw="$(read_env DB_APP_PASSWORD)"
    [ -n "$pw" ] || { echo "LỖI: chưa có DB_APP_PASSWORD trong $ENVF. Lần đầu hãy chạy:  $0 --init" >&2; exit 1; }
fi
# Chỉ chữ và số, đủ dài: vừa an toàn khi nhúng vào lệnh psql, vừa đủ mạnh.
[[ "$pw" =~ ^[A-Za-z0-9]{32,}$ ]] || { echo "LỖI: DB_APP_PASSWORD phải gồm ít nhất 32 chữ hoặc số (không ký tự đặc biệt)." >&2; exit 1; }

echo "Cập nhật tài khoản adh_app trong container ${cid:0:12}..."
{
    cat "$HERE/db/roles.sql"
    printf "\\\\set app_pw '%s'\n" "$pw"
    printf "ALTER ROLE adh_app PASSWORD :'app_pw';\n"
} | psql_owner
if [ "$mode" = init ]; then
    # Chỉ ghi vào .env SAU KHI tài khoản đã tạo xong. Giữ nguyên quyền của tệp; tệp không kết thúc bằng xuống dòng thì thêm trước.
    [ -z "$(tail -c1 "$ENVF")" ] || printf '\n' >> "$ENVF"
    printf '# Tài khoản ứng dụng ít quyền (infra/db/roles.sql). Quay về crm: đặt CẢ HAI dòng này thành chú thích rồi tạo lại container app.\nDB_APP_USER=adh_app\nDB_APP_PASSWORD=%s\n' "$pw" >> "$ENVF"
    echo "Đã ghi DB_APP_USER và DB_APP_PASSWORD vào $ENVF (mật khẩu không in ra)."
fi
unset pw
echo "Xong. Kiểm: $0 --check"
echo "Ứng dụng CHƯA đổi tài khoản cho tới khi tạo lại container app (./deploy.sh deploy, nên làm sau 22:00; xem docs/RUNBOOK.md mục B.5d)."
