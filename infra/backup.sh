#!/usr/bin/env bash
# Sao lưu cơ sở dữ liệu: nén, (tùy chọn) mã hóa bằng age, giữ KEEP_DAYS ngày, (tùy chọn) chép ra ngoài máy chủ.
# Chạy hằng ngày bằng cron, ví dụ:  17 3 * * * /đường/dẫn/infra/backup.sh >> /var/log/adh-backup.log 2>&1
# Biến môi trường: BACKUP_DIR, KEEP_DAYS, BACKUP_AGE_RECIPIENT, BACKUP_REMOTE_CMD, PG_DUMP_CMD, BACKUP_EXTRA_DBS (xem .env.example).
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
[ -f "$HERE/.env" ] && set -a && . "$HERE/.env" && set +a

BACKUP_DIR="${BACKUP_DIR:-/var/backups/adh}"
KEEP_DAYS="${KEEP_DAYS:-14}"
# COMPOSE_FILE có thể là DANH SÁCH cách nhau bằng dấu hai chấm (D23: docker-compose.shared.yml:docker-compose.zalo-2.yml); cờ -f chỉ nhận một tệp,
# nên tách ra thành nhiều cờ -f. Một tệp thì y như trước.
compose_f=""
IFS=: read -ra _cf <<<"${COMPOSE_FILE:-docker-compose.prod.yml}"
for _f in "${_cf[@]}"; do compose_f="$compose_f -f $HERE/$_f"; done
PG_DUMP_CMD="${PG_DUMP_CMD:-${DOCKER_SUDO:-}docker compose$compose_f --env-file $HERE/.env exec -T postgres pg_dump -U crm -d crm}"

umask 077
mkdir -p "$BACKUP_DIR"
stamp="$(date +%Y%m%d-%H%M%S)"
tmp=""
trap '[ -z "$tmp" ] || rm -f "$tmp"' EXIT

# backup_one <tiền tố tên tệp> <lệnh pg_dump>. Mỗi bước tự kiểm lỗi vì hàm còn được gọi sau "if", nơi set -e không có tác dụng.
backup_one() {
    local prefix="$1" cmd="$2" out final size
    out="$BACKUP_DIR/$prefix-$stamp.sql.gz"
    tmp="$out.partial"
    # pipefail: nếu pg_dump lỗi thì cả lệnh lỗi, không để lại file giả.
    # shellcheck disable=SC2086
    $cmd | gzip -9 > "$tmp" || return 1
    gzip -t "$tmp" || return 1
    size="$(gzip -dc "$tmp" | wc -c)"
    if [ "$size" -lt 1000 ]; then
        echo "LỖI: bản sao lưu $prefix quá nhỏ ($size byte), có thể pg_dump không chạy đúng." >&2
        return 1
    fi

    if [ -n "${BACKUP_AGE_RECIPIENT:-}" ]; then
        age -r "$BACKUP_AGE_RECIPIENT" -o "$out.age" "$tmp" || return 1
        rm -f "$tmp"
        final="$out.age"
    else
        mv "$tmp" "$out" || return 1
        final="$out"
    fi
    tmp=""
    chmod 600 "$final" || return 1

    # giữ lại KEEP_DAYS ngày gần nhất
    find "$BACKUP_DIR" -maxdepth 1 -name "$prefix-*.sql.gz*" -mtime +"$KEEP_DAYS" -delete || return 1

    if [ -n "${BACKUP_REMOTE_CMD:-}" ]; then
        # shellcheck disable=SC2086
        $BACKUP_REMOTE_CMD "$final" || return 1
    fi
    echo "Đã sao lưu: $final ($size byte chưa nén)"
}

backup_one adh "$PG_DUMP_CMD"

# Database khác cùng Postgres (BACKUP_EXTRA_DBS=hub, nhiều cái cách nhau bằng dấu phẩy). Lỗi ở đây chỉ báo, không làm hỏng sao lưu hay lần
# deploy của adh; Worker giám sát sẽ cảnh báo khi bản của database đó quá cũ.
IFS=, read -ra extra <<<"${BACKUP_EXTRA_DBS:-}"
for db in "${extra[@]}"; do
    if ! [[ "$db" =~ ^[a-z][a-z0-9_]{0,30}$ ]] || [ "$db" = adh ] || [ "$db" = crm ] || [[ "$PG_DUMP_CMD" != *" -d crm" ]]; then
        echo "CẢNH BÁO: bỏ qua sao lưu thêm '$db' (tên không hợp lệ hoặc PG_DUMP_CMD không kết thúc bằng '-d crm')." >&2
    elif ! backup_one "$db" "${PG_DUMP_CMD% -d crm} -d $db"; then
        [ -z "$tmp" ] || rm -f "$tmp"
        echo "CẢNH BÁO: sao lưu $db hỏng, bản của adh vẫn tốt." >&2
    fi
done
