# shellcheck shell=bash
# Hàm dùng chung cho các script phân tích (analytics-*.sh, log-archive.sh). KHÔNG chạy trực tiếp; chỉ `source`.
# Cố ý KHÔNG đọc .env như mã và KHÔNG gọi docker compose (khỏi cần khóa bí mật): tìm container bằng nhãn của Docker Compose.

# Docker cần sudo nếu người dùng không thuộc nhóm docker (giống deploy.sh). -n: không bao giờ hỏi mật khẩu (chạy được từ cron).
if docker info >/dev/null 2>&1; then DOCKER="docker"; else DOCKER="sudo -n docker"; fi

ADH_PROJECT="${ADH_PROJECT:-adh}"

# In mã container của một dịch vụ trong dự án compose (rỗng nếu không có). $1 tên dịch vụ, $2 "-a" để gồm cả container đã dừng.
compose_container() {
    local all=""; [ "${2:-}" = "-a" ] && all="-a"
    # shellcheck disable=SC2086
    $DOCKER ps -q $all --filter "label=com.docker.compose.project=$ADH_PROJECT" --filter "label=com.docker.compose.service=$1"
}

postgres_container() {
    local id
    id="$(compose_container postgres | head -n1)"
    [ -n "$id" ] || { echo "LỖI: không thấy container postgres của dự án '$ADH_PROJECT' đang chạy (máy này có đúng là máy chủ Adh không?)." >&2; return 1; }
    printf '%s' "$id"
}

# RAM còn trống (MB).
free_mb() { awk '/MemAvailable/ {print int($2/1024)}' /proc/meminfo; }
