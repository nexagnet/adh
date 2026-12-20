#!/usr/bin/env bash
# Thử db-roles-setup.sh bằng docker giả (không cần Docker, mạng hay máy chủ thật): mật khẩu không nằm trên dòng lệnh, --init ghi .env đúng và không ghi đè,
# --check chỉ đọc. Phần quyền thật của adh_app được thử ở test Java DbRolesTest.
#   infra/test-db-roles.sh
set -uo pipefail
SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/fake" "$T/infra/db"
cp "$SRC/db-roles-setup.sh" "$SRC/analytics-lib.sh" "$T/infra/"
cp "$SRC/db/roles.sql" "$T/infra/db/"
export FAKE="$T/fake"

cat >"$T/bin/docker" <<'EOF2'
#!/usr/bin/env bash
case "$1" in
  info) exit 0 ;;
  ps) echo pg0fake0001xx ;;
  exec) echo "docker $*" >>"$FAKE/calls"; cat >"$FAKE/stdin.$(date +%s%N)"; [ -f "$FAKE/fail" ] && exit 1; exit 0 ;;
esac
EOF2
chmod +x "$T/bin/docker"
export PATH="$T/bin:$PATH"

fails=0
ok() { echo "  ok: $1"; }
bad() { echo "  LỖI: $1"; fails=$((fails + 1)); }
cd "$T/infra" || exit 1

echo "1. --init: tạo mật khẩu, áp dụng, rồi ghi .env"
printf 'DB_PASSWORD=x\nAPP_ADMIN_PASSWORD=y' >.env   # cố ý không có xuống dòng cuối
./db-roles-setup.sh --init >"$T/out" 2>&1 && ok "chạy được" || { bad "lỗi"; cat "$T/out"; }
pw="$(grep '^DB_APP_PASSWORD=' .env | cut -d= -f2-)"
[[ "$pw" =~ ^[0-9a-f]{48}$ ]] && ok "mật khẩu ngẫu nhiên 48 ký tự hex đã vào .env" || bad "mật khẩu trong .env sai: ${#pw} ký tự"
grep -qx 'DB_APP_USER=adh_app' .env && ok "có DB_APP_USER=adh_app" || bad "thiếu DB_APP_USER"
grep -qx 'APP_ADMIN_PASSWORD=y' .env && ok "dòng cũ không bị dính vào dòng mới" || bad "dòng cuối .env bị hỏng"
grep -qF "$pw" "$T/out" && bad "mật khẩu bị in ra màn hình" || ok "mật khẩu không in ra màn hình"
grep -qF "$pw" "$FAKE/calls" && bad "mật khẩu nằm trên dòng lệnh docker" || ok "mật khẩu không nằm trên dòng lệnh docker"
stdin_all="$(cat "$FAKE"/stdin.* 2>/dev/null)"
grep -qF "set app_pw '$pw'" <<<"$stdin_all" && ok "mật khẩu đi qua stdin vào psql" || bad "stdin không có lệnh đặt mật khẩu"
grep -qF "ALTER ROLE adh_app PASSWORD :'app_pw'" <<<"$stdin_all" && ok "đặt mật khẩu bằng biến psql, không nhúng chữ" || bad "thiếu ALTER ROLE ... PASSWORD"
grep -q -- "-U crm -d crm" "$FAKE/calls" && ok "chạy bằng tài khoản chủ crm" || bad "không dùng crm"

echo "2. --init lần hai: không ghi đè"
cp .env "$T/env.before"
./db-roles-setup.sh --init >"$T/out" 2>&1 && bad "ghi đè .env" || ok "từ chối"
cmp -s .env "$T/env.before" && ok ".env không đổi" || bad ".env bị đổi"

echo "3. áp dụng lại không tham số: đọc mật khẩu từ .env"
rm -f "$FAKE"/stdin.* "$FAKE/calls"
./db-roles-setup.sh >"$T/out" 2>&1 && ok "chạy được" || { bad "lỗi"; cat "$T/out"; }
stdin_all="$(cat "$FAKE"/stdin.* 2>/dev/null)"
grep -qF "set app_pw '$pw'" <<<"$stdin_all" && ok "dùng mật khẩu trong .env" || bad "không dùng mật khẩu trong .env"

echo "4. mật khẩu yếu hoặc có ký tự lạ bị từ chối, không gọi docker exec"
rm -f "$FAKE"/stdin.* "$FAKE/calls"
printf 'DB_APP_USER=adh_app\nDB_APP_PASSWORD=ngan\n' >.env
./db-roles-setup.sh >/dev/null 2>&1 && bad "nhận mật khẩu ngắn" || ok "từ chối mật khẩu ngắn"
printf "DB_APP_USER=adh_app\nDB_APP_PASSWORD=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'; DROP TABLE x; --\n" >.env
./db-roles-setup.sh >/dev/null 2>&1 && bad "nhận mật khẩu có dấu nháy" || ok "từ chối ký tự đặc biệt"
[ ! -e "$FAKE/calls" ] && ok "không có docker exec nào được gọi" || bad "docker exec bị gọi"

echo "5. psql lỗi thì --init KHÔNG ghi .env"
printf 'DB_PASSWORD=x\n' >.env; touch "$FAKE/fail"
./db-roles-setup.sh --init >/dev/null 2>&1 && bad "báo thành công dù psql lỗi" || ok "báo lỗi"
grep -q DB_APP .env && bad "đã ghi .env dù psql lỗi" || ok ".env không bị ghi"
rm -f "$FAKE/fail"

echo "6. --check chỉ đọc: không đưa SQL ghi nào vào psql"
rm -f "$FAKE"/stdin.* "$FAKE/calls"
./db-roles-setup.sh --check >/dev/null 2>&1 && ok "chạy được" || bad "lỗi"
grep -qE -- "-c (CREATE|ALTER|GRANT|REVOKE|DROP|INSERT|UPDATE|DELETE|TRUNCATE)" "$FAKE/calls" && bad "--check có lệnh ghi" || ok "mọi câu -c đều là SELECT/SHOW"
stdin_all="$(cat "$FAKE"/stdin.* 2>/dev/null)"
[ -n "$stdin_all" ] && bad "--check đưa SQL qua stdin" || ok "không có SQL qua stdin"

[ "$fails" -eq 0 ] && echo "TẤT CẢ ĐẠT" || { echo "$fails LỖI"; exit 1; }
