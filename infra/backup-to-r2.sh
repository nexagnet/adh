#!/usr/bin/env bash
# Đẩy MỘT bản sao lưu ĐÃ MÃ HÓA (.sql.gz.age) lên Cloudflare R2 qua Worker adh-backup-gateway.
# Dùng làm BACKUP_REMOTE_CMD trong infra/.env (backup.sh gọi với đường dẫn tệp là tham số đầu).
# Cần: R2_GATEWAY_URL (ví dụ https://adh-backup-gateway.<tên>.workers.dev) và R2_TOKEN_FILE (tệp chứa token, chmod 600).
# Từ chối mọi tệp không phải .age: không bao giờ đưa bản chưa mã hóa ra ngoài máy chủ.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
[ -f "$HERE/.env" ] && set -a && . "$HERE/.env" && set +a

file="${1:-}"
[ -n "$file" ] && [ -f "$file" ] || { echo "LỖI: thiếu tệp sao lưu để đẩy lên R2." >&2; exit 2; }
case "$file" in *.sql.gz.age) ;; *) echo "LỖI: chỉ đẩy tệp .sql.gz.age (đã mã hóa), không đẩy: $file" >&2; exit 3 ;; esac
: "${R2_GATEWAY_URL:?LỖI: chưa đặt R2_GATEWAY_URL}"
token_file="${R2_TOKEN_FILE:-$HOME/.adh-r2-token}"
[ -r "$token_file" ] || { echo "LỖI: không đọc được $token_file" >&2; exit 4; }

name="$(basename "$file")"
# Token đưa qua tệp cấu hình curl trên stdin để không lộ trong danh sách tiến trình.
printf 'header = "Authorization: Bearer %s"\n' "$(tr -d '\r\n' < "$token_file")" |
    curl --fail --silent --show-error --retry 3 --retry-delay 10 --max-time 300 \
         -K - -T "$file" "${R2_GATEWAY_URL%/}/upload/$name" >/dev/null
echo "Đã đẩy lên R2: $name"
