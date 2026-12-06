#!/usr/bin/env bash
# 未见之信一键部署/启动脚本
# 新机器、更新 JAR、重启项目均使用同一条命令：
#   sudo JASYPT_PASSWORD=your_password SERVER_PORT=18080 ./start.sh

set -euo pipefail

red()    { echo -e "\033[31m$1\033[0m"; }
green()  { echo -e "\033[32m$1\033[0m"; }
yellow() { echo -e "\033[33m$1\033[0m"; }

APP_NAME="unseen-letter"
APP_DIR="${APP_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)}"
CONFIG_DIR="${APP_DIR}/config"
SERVICE_NAME="${APP_NAME}.service"
SERVICE_FILE="/etc/systemd/system/${SERVICE_NAME}"
ENV_DIR="/etc/unseen-letter"
ENV_FILE="${ENV_DIR}/${APP_NAME}.env"
PID_FILE="${APP_DIR}/${APP_NAME}.pid"
HTTP_PORT="${SERVER_PORT:-8080}"
JAVA_XMS="${JAVA_XMS:-256m}"
JAVA_XMX="${JAVA_XMX:-512m}"
JAVA_MAX_METASPACE="${JAVA_MAX_METASPACE:-96m}"
JAVA_MAX_DIRECT="${JAVA_MAX_DIRECT:-64m}"
SWAP_SIZE="${SWAP_SIZE:-2G}"

find_latest_jar() {
    local latest_jar=""
    local latest_version=""
    local jar filename version
    for jar in "${APP_DIR}"/${APP_NAME}-*.jar; do
        [ -f "$jar" ] || continue
        filename=$(basename "$jar")
        version=$(echo "$filename" | grep -oP '(?<=unseen-letter-)\d+\.\d+\.\d+(?=\.jar)' || true)
        [ -z "$version" ] && continue
        if [ -z "$latest_version" ] || [ "$(printf '%s\n' "$latest_version" "$version" | sort -V | tail -n 1)" = "$version" ]; then
            latest_version="$version"
            latest_jar="$jar"
        fi
    done
    echo "$latest_jar"
}

JAR_FILE="$(find_latest_jar)"
if [ -z "$JAR_FILE" ]; then
    red "错误：未找到 ${APP_NAME}-*.jar 文件"
    exit 1
fi
JAR_BASENAME=$(basename "$JAR_FILE")
APP_VERSION=$(echo "$JAR_BASENAME" | grep -oP '(?<=unseen-letter-)\d+\.\d+\.\d+')
LOG_DIR="${LOG_DIR:-${APP_DIR}/Log}"
LOG_FILE="${LOG_DIR}/output_${APP_VERSION}.log"

if [ "${1:-}" = "--run" ]; then
    if [ -z "${JASYPT_PASSWORD:-}" ]; then
        red "错误：JASYPT_PASSWORD 未设置"
        exit 1
    fi
    mkdir -p "$LOG_DIR"
    cd "$APP_DIR"
    # 页面与日志目录跟随 APP_DIR，搬机器/换目录不用改代码
    PAGES_PATH="${PAGES_DIR:-${APP_DIR}/pages/}"
    LOG_PATH="${LOG_DIR:-${APP_DIR}/Log}"
    exec java \
        -Xms"${JAVA_XMS}" -Xmx"${JAVA_XMX}" \
        -XX:+UseG1GC -XX:MaxGCPauseMillis=200 \
        -XX:InitiatingHeapOccupancyPercent=35 \
        -XX:MaxMetaspaceSize="${JAVA_MAX_METASPACE}" \
        -XX:MaxDirectMemorySize="${JAVA_MAX_DIRECT}" \
        -Xss512k -XX:+UseStringDeduplication -XX:+ExitOnOutOfMemoryError \
        -Djava.security.egd=file:/dev/./urandom \
        -jar "$JAR_FILE" \
        --spring.main.allow-bean-definition-overriding=true \
        --server.port="${HTTP_PORT}" \
        --spring.config.additional-location="optional:file:${CONFIG_DIR}/" \
        --app.pages-dir="${PAGES_PATH}" \
        --app.log-dir="${LOG_PATH}"
fi

if [ "$(id -u)" -ne 0 ]; then
    red "错误：请使用 sudo 执行此脚本"
    echo "示例：sudo JASYPT_PASSWORD=your_password SERVER_PORT=18080 ./start.sh"
    exit 1
fi

REQUESTED_JASYPT="${JASYPT_PASSWORD:-}"
REQUESTED_SERVER_PORT="${SERVER_PORT:-}"
if [ -f "$ENV_FILE" ]; then
    . "$ENV_FILE"
fi
[ -n "$REQUESTED_JASYPT" ] && JASYPT_PASSWORD="$REQUESTED_JASYPT"
[ -n "$REQUESTED_SERVER_PORT" ] && SERVER_PORT="$REQUESTED_SERVER_PORT"
HTTP_PORT="${SERVER_PORT:-$HTTP_PORT}"
if [ -z "${JASYPT_PASSWORD:-}" ]; then
    red "错误：JASYPT_PASSWORD 未设置，且未找到 $ENV_FILE"
    exit 1
fi

echo "============================================"
echo " 未见之信 (Unseen Letter) 一键部署/启动"
echo " 自动识别: ${JAR_BASENAME}"
echo "============================================"
mkdir -p "$LOG_DIR" "$ENV_DIR" "$CONFIG_DIR"

# 1. 创建并持久化 swap。已有 swap 时不会重复创建。
yellow "[1/5] 检查 swap..."
if ! swapon --show=NAME --noheadings 2>/dev/null | grep -q .; then
    if [ ! -f /swapfile ]; then
        if ! fallocate -l "$SWAP_SIZE" /swapfile 2>/dev/null; then
            swap_mb=2048
            if [[ "$SWAP_SIZE" =~ ^([0-9]+)G$ ]]; then
                swap_mb=$((BASH_REMATCH[1] * 1024))
            fi
            dd if=/dev/zero of=/swapfile bs=1M count="$swap_mb" status=progress
        fi
        chmod 600 /swapfile
        mkswap /swapfile >/dev/null
    fi
    swapon /swapfile
fi
if [ -f /swapfile ]; then
    grep -qE '^[[:space:]]*/swapfile[[:space:]]' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi

# 2. 持久化 swappiness=10，兼容阿里云镜像中的加载顺序。
yellow "[2/5] 设置内存回收策略..."
mkdir -p /etc/sysctl.d
printf 'vm.swappiness=10\n' > /etc/sysctl.d/99-unseen-letter.conf
if [ -f /etc/sysctl.conf ]; then
    sed -i '/^[[:space:]]*vm\.swappiness[[:space:]]*=/d' /etc/sysctl.conf
fi
printf 'vm.swappiness=10\n' >> /etc/sysctl.conf
sysctl -p /etc/sysctl.conf >/dev/null

# 3. 保存 systemd 环境。密钥只存放在 root 可读文件中。
yellow "[3/5] 更新服务配置..."
umask 077
cat > "$ENV_FILE" <<EOF
JASYPT_PASSWORD=${JASYPT_PASSWORD}
SERVER_PORT=${HTTP_PORT}
JAVA_XMS=${JAVA_XMS}
JAVA_XMX=${JAVA_XMX}
JAVA_MAX_METASPACE=${JAVA_MAX_METASPACE}
JAVA_MAX_DIRECT=${JAVA_MAX_DIRECT}
MONITORING_ALERT_EMAIL=${MONITORING_ALERT_EMAIL:-admin@example.com}
EOF
chmod 600 "$ENV_FILE"

if ! id -u unseen-letter >/dev/null 2>&1; then
    useradd --system --no-create-home --shell /sbin/nologin unseen-letter
fi
mkdir -p "$LOG_DIR"
chown -R unseen-letter:unseen-letter "$LOG_DIR"

cat > "$SERVICE_FILE" <<EOF
[Unit]
Description=Unseen Letter backend
After=network-online.target mysqld.service
Wants=network-online.target

[Service]
Type=simple
User=unseen-letter
Group=unseen-letter
WorkingDirectory=${APP_DIR}
EnvironmentFile=${ENV_FILE}
ExecStart=${APP_DIR}/start.sh --run
Restart=always
RestartSec=10
StartLimitIntervalSec=300
StartLimitBurst=5
TimeoutStopSec=30
KillSignal=SIGTERM
SuccessExitStatus=143
LimitNOFILE=65535
StandardOutput=journal
StandardError=journal

[Install]
WantedBy=multi-user.target
EOF

chmod +x "$APP_DIR/start.sh"
systemctl daemon-reload
systemctl enable "$SERVICE_NAME" >/dev/null

# 4. 停止旧版 nohup 进程（首次迁移时使用）；之后统一交给 systemd。
yellow "[4/5] 重启应用服务..."
if systemctl is-active --quiet "$SERVICE_NAME"; then
    systemctl restart "$SERVICE_NAME"
elif [ -f "$PID_FILE" ]; then
    old_pid=$(cat "$PID_FILE" 2>/dev/null || true)
    if [ -n "$old_pid" ] && kill -0 "$old_pid" 2>/dev/null; then
        kill "$old_pid" 2>/dev/null || true
        for _ in 1 2 3 4 5; do
            kill -0 "$old_pid" 2>/dev/null || break
            sleep 1
        done
        kill -9 "$old_pid" 2>/dev/null || true
    fi
    rm -f "$PID_FILE"
    systemctl start "$SERVICE_NAME"
else
    systemctl start "$SERVICE_NAME"
fi

# 5. 健康检查。
yellow "[5/5] 等待应用就绪..."
for _ in $(seq 1 30); do
    if curl -fsS "http://127.0.0.1:${HTTP_PORT}/healthz" >/dev/null 2>&1; then
        green "============================================"
        green " 启动成功! (${APP_VERSION})"
        green " PID: $(systemctl show -p MainPID --value "$SERVICE_NAME")"
        green " 端口: ${HTTP_PORT}"
        green " swap: $(swapon --show=SIZE --noheadings | head -n 1 | xargs || true)"
        green " 日志: journalctl -u ${SERVICE_NAME} -f"
        green "============================================"
        exit 0
    fi
    sleep 1
done

red "应用启动失败或尚未就绪，请查看："
systemctl status "$SERVICE_NAME" --no-pager || true
journalctl -u "$SERVICE_NAME" -n 50 --no-pager || true
exit 1
