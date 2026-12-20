#!/usr/bin/env bash
# Thử log-archive.sh và analytics-psql.sh bằng docker giả (không cần Docker, mạng hay máy chủ thật).
#   infra/test-analytics.sh
set -uo pipefail
SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
T="$(mktemp -d)"; trap 'rm -rf "$T"' EXIT
mkdir -p "$T/bin" "$T/fake"
export FAKE="$T/fake" ADH_LOG_DIR="$T/logs" HOME="$T"

# docker giả: ps trả mã container giả; logs đọc từ $FAKE/<mã>.log và hiểu --since (>= mốc, như Docker); exec ghi lại lệnh.
cat >"$T/bin/docker" <<'EOF2'
#!/usr/bin/env bash
case "$1" in
  info) exit 0 ;;
  ps) case "$*" in
        *project=adh-zalo-bridge-2*service=zalo-bridge*) echo brg0fake0001xx ;;
        *service=app*) echo app0fake0001xx ;;
        *service=postgres*) echo pg0fake0001xx ;;
      esac ;;
  logs) shift; since=""; cid=""
        while [ $# -gt 0 ]; do case "$1" in --timestamps) ;; --since) since="$2"; shift ;; *) cid="$1" ;; esac; shift; done
        f="$FAKE/$cid.log"; [ -f "$f" ] || exit 0
        if [ -n "$since" ]; then awk -v s="$since" '$1 >= s' "$f"; else cat "$f"; fi ;;
  exec) echo "docker $*" >>"$FAKE/exec.calls"; cat >/dev/null ;;
esac
EOF2
chmod +x "$T/bin/docker"
export PATH="$T/bin:$PATH"

fails=0
ok() { echo "  ok: $1"; }
bad() { echo "  LỖI: $1"; fails=$((fails + 1)); }

echo "1. log-archive.sh: chia theo ngày, không trùng, không mất khi chạy lại"
printf '%s\n' '2026-11-28T23:59:58.100000000Z a' '2026-11-29T00:00:01.000000000Z b' >"$FAKE/app0fake0001xx.log"
"$SRC/log-archive.sh" >/dev/null 2>&1 || bad "lần 1 lỗi"
printf '%s\n' '2026-11-29T00:00:05.500000000Z c' >>"$FAKE/app0fake0001xx.log"
"$SRC/log-archive.sh" >/dev/null 2>&1 || bad "lần 2 lỗi"
"$SRC/log-archive.sh" >/dev/null 2>&1 || bad "lần 3 lỗi"
[ "$(cat "$T/logs/adh_app-2026-11-28.log")" = "2026-11-28T23:59:58.100000000Z a" ] && ok "dòng ngày 28 nằm đúng tệp" || bad "tệp ngày 28 sai"
[ "$(wc -l <"$T/logs/adh_app-2026-11-29.log")" -eq 2 ] && ok "ngày 29 có đúng 2 dòng (không trùng)" || { bad "ngày 29 sai"; cat "$T/logs/adh_app-2026-11-29.log"; }
[ ! -e "$T/logs/adh_zalo-bridge-2026-11-29.log" ] && ok "dịch vụ không có thì bỏ qua" || bad "tạo tệp cho dịch vụ không tồn tại"

echo "2. container bị tạo lại: log cũ đã lưu vẫn còn, log mới được thêm"
rm -f "$FAKE/app0fake0001xx.log"
"$SRC/log-archive.sh" >/dev/null 2>&1 || bad "lỗi khi container mất"
[ "$(wc -l <"$T/logs/adh_app-2026-11-29.log")" -eq 2 ] && ok "log đã lưu không bị mất" || bad "log đã lưu bị mất"

echo "2b. ADH_LOG_PROJECT chọn đúng dự án compose (cầu nối 2 ở MatBao)"
printf '%s\n' '2026-11-29T10:00:00.000000000Z brg' >"$FAKE/brg0fake0001xx.log"
ADH_LOG_PROJECT=adh-zalo-bridge-2 ADH_LOG_SERVICES=zalo-bridge "$SRC/log-archive.sh" >/dev/null 2>&1 || bad "lỗi với ADH_LOG_PROJECT"
[ -s "$T/logs/adh-zalo-bridge-2_zalo-bridge-2026-11-29.log" ] && ok "log cầu nối 2 được lưu theo tên dự án" || bad "ADH_LOG_PROJECT không có tác dụng"

echo "3. analytics-psql.sh từ chối câu nguy hiểm, không gọi docker exec"
rm -f "$FAKE/exec.calls"
"$SRC/analytics-psql.sh" '\! id' >/dev/null 2>&1 && bad "nhận câu có dấu \\" || ok "từ chối dấu \\"
"$SRC/analytics-psql.sh" "SELECT 1" "-U" >/dev/null 2>&1 && bad "nhận nhiều tham số" || ok "từ chối nhiều tham số"
"$SRC/analytics-psql.sh" "   " >/dev/null 2>&1 && bad "nhận câu rỗng" || ok "từ chối câu rỗng"
[ ! -e "$FAKE/exec.calls" ] && ok "không có docker exec nào được gọi" || bad "docker exec bị gọi"
echo "4. analytics-psql.sh luôn dùng tài khoản analytics_ro"
"$SRC/analytics-psql.sh" "SELECT 1" >/dev/null 2>&1
grep -q -- "-U analytics_ro" "$FAKE/exec.calls" && ok "chạy bằng analytics_ro" || bad "không dùng analytics_ro"

echo "5. db-roles-setup.sh (tài khoản ứng dụng ít quyền): chạy bộ thử riêng"
"$SRC/test-db-roles.sh" >"$T/db-roles.out" 2>&1 && ok "test-db-roles.sh đạt" || { bad "test-db-roles.sh lỗi"; cat "$T/db-roles.out"; }

[ "$fails" -eq 0 ] && echo "TẤT CẢ ĐẠT" || { echo "$fails LỖI"; exit 1; }
