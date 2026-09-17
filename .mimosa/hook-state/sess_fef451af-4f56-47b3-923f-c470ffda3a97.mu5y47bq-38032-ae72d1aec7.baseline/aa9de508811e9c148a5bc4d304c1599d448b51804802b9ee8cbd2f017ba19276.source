#!/bin/bash
# 肥哥校园 — 蓝绿部署脚本
# 用法: ./scripts/blue-green-deploy.sh [blue|green]
#
# 流程:
# 1. 确定当前活跃环境 (blue/green)
# 2. 确保 Nginx 使用蓝绿配置
# 3. 启动非活跃环境
# 4. 等待健康检查通过（带自动回滚）
# 5. 切换 Nginx upstream 到新环境
# 6. 验证切换后服务可用性
# 7. 保留旧环境 10 分钟用于回滚
#
# G-2修复: 完善健康检查和自动回滚机制
# - 健康检查增加详细状态输出
# - 切换后二次验证，失败自动回滚
# - 支持从项目目录或绝对路径运行

set -euo pipefail

# G-2修复: 自动检测项目根目录，不硬编码路径
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

# 如果 /opt/feige-campus 存在则使用它（生产环境），否则使用脚本所在的项目目录
if [ -d "/opt/feige-campus" ]; then
    PROJECT_ROOT="/opt/feige-campus"
fi

COMPOSE_FILE="$PROJECT_ROOT/docker-compose.yml"
BLUE_GREEN_BASE="$PROJECT_ROOT/docker-compose.blue-green-base.yml"
NGINX_CONF="$PROJECT_ROOT/docker/nginx/nginx-blue-green.conf"
BACKEND_BLUE_PORT=8083
BACKEND_GREEN_PORT=8085
HEALTH_CHECK_PATH="/actuator/health"
MAX_RETRIES=30
RETRY_INTERVAL=5

# 确定目标环境
TARGET=${1:-}
if [ -z "$TARGET" ]; then
    # 自动检测: 检查 Nginx 配置中 backend_active upstream 块指向哪个环境
    # 不能用全局 grep，因为 backend_blue/backend_green upstream 定义中也包含相同的 server 行
    ACTIVE_SERVER=$(awk '
        /upstream backend_active[[:space:]]*{/ {in_block=1; next}
        in_block && /^}/ {in_block=0}
        in_block && /server[[:space:]]+backend-blue:8083;/ {print "blue"}
        in_block && /server[[:space:]]+backend-green:8085;/ {print "green"}
    ' "$NGINX_CONF" 2>/dev/null)
    if [ "$ACTIVE_SERVER" = "blue" ]; then
        TARGET="green"
    elif [ "$ACTIVE_SERVER" = "green" ]; then
        TARGET="blue"
    else
        echo "  ⚠️ 无法从 Nginx 配置检测当前活跃环境，默认部署 Blue"
        TARGET="blue"
    fi
fi

ACTIVE=$([ "$TARGET" = "blue" ] && echo "green" || echo "blue")
COMPOSE_OVERRIDE="$PROJECT_ROOT/docker-compose.${TARGET}.yml"
ACTIVE_OVERRIDE="$PROJECT_ROOT/docker-compose.${ACTIVE}.yml"
TARGET_PORT=$([ "$TARGET" = "blue" ] && echo $BACKEND_BLUE_PORT || echo $BACKEND_GREEN_PORT)

echo "=========================================="
echo "  肥哥校园蓝绿部署"
echo "  当前活跃: $ACTIVE"
echo "  部署目标: $TARGET (port $TARGET_PORT)"
echo "  项目路径: $PROJECT_ROOT"
echo "=========================================="

# Step 1: 拉取最新代码
echo "📦 [1/8] 拉取最新代码..."
cd "$PROJECT_ROOT"
if [ -d .git ]; then
    # INFRA-DEPLOY-01修复: 处理生产环境可能的本地修改，避免 git pull 失败导致部署中止
    git stash --include-untracked -q 2>/dev/null || true
    git pull origin main || {
        echo "  ⚠️ git pull 失败，尝试恢复 stash 后继续..."
        git stash pop -q 2>/dev/null || true
    }
    # 恢复 stash 中的本地修改（如果有）
    git stash pop -q 2>/dev/null || true
else
    echo "  ⚠️ 非 git 仓库，跳过 git pull"
fi

# Step 2: 拉取最新镜像
echo "🐳 [2/8] 拉取最新 Docker 镜像..."
docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" pull 2>/dev/null || true

# BUG-24修复: 预创建慢查询日志目录并赋予 mysql 用户(999:999)属主，
# 否则 mysqld 无法创建 slow.log，启动时会静默禁用慢查询日志
if ! install -d -o 999 -g 999 "$PROJECT_ROOT/logs/mysql" 2>/dev/null; then
    echo "  ⚠️ 无法创建/授权 $PROJECT_ROOT/logs/mysql（需要 root），请手动执行:"
    echo "     sudo install -d -o 999 -g 999 $PROJECT_ROOT/logs/mysql"
fi

# Step 3: 确保 Nginx 使用蓝绿配置
echo "🔧 [3/8] 检查 Nginx 蓝绿配置..."
# 检查 nginx 是否在运行且使用蓝绿配置
if ! docker ps --format '{{.Names}}' | grep -q 'feige-nginx'; then
    echo "  → Nginx 未运行, 启动中间件与 Nginx..."
    # BUG-12修复: 只启动中间件与 Nginx，不启动基础 backend/admin（蓝绿环境由独立
    # service backend-blue|green / admin-blue|green 提供，全量 up -d 会重复启动）
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" up -d mysql redis rabbitmq nginx
    sleep 5
elif ! docker exec feige-nginx cat /etc/nginx/nginx.conf 2>/dev/null | grep -q 'backend_active'; then
    echo "  → Nginx 未使用蓝绿配置, 切换中..."
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" up -d --no-deps nginx
    sleep 3
    # 验证 nginx 是否正确加载了蓝绿配置
    if ! docker exec feige-nginx cat /etc/nginx/nginx.conf 2>/dev/null | grep -q 'backend_active'; then
        echo "  ❌ Nginx 蓝绿配置加载失败！"
        exit 1
    fi
fi
echo "  ✅ Nginx 蓝绿配置已就绪"

# Step 4: 启动目标环境
echo "🚀 [4/8] 启动 $TARGET 环境..."
# BUG-12修复: 目标环境为独立 service（backend-blue|green / admin-blue|green），
# 新旧两套环境可同时在线，启动过程不影响当前活跃环境
docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "$COMPOSE_OVERRIDE" up -d --build --no-deps "backend-$TARGET" "admin-$TARGET"

# Step 5: 等待健康检查
echo "🏥 [5/8] 等待 $TARGET 环境健康检查 (port $TARGET_PORT, 最多 $((MAX_RETRIES * RETRY_INTERVAL))s)..."

RETRY=0
HEALTH_RESPONSE=""
while [ $RETRY -lt $MAX_RETRIES ]; do
    HEALTH_RESPONSE=$(curl -sf "http://localhost:$TARGET_PORT$HEALTH_CHECK_PATH" 2>/dev/null || echo "")
    if [ -n "$HEALTH_RESPONSE" ]; then
        # 检查健康状态是否为 UP
        if echo "$HEALTH_RESPONSE" | grep -q '"status":"UP"'; then
            echo "  ✅ 健康检查通过 (attempt $((RETRY+1))/$MAX_RETRIES)"
            echo "  📊 响应: $(echo "$HEALTH_RESPONSE" | head -c 200)"
            break
        else
            HEALTH_STATUS=$(echo "$HEALTH_RESPONSE" | grep -o '"status":"[^"]*"' | head -1 || echo "unknown")
            echo "  ⏳ 健康状态: $HEALTH_STATUS (attempt $((RETRY+1))/$MAX_RETRIES)"
        fi
    else
        echo "  ⏳ 等待中... (attempt $((RETRY+1))/$MAX_RETRIES)"
    fi
    RETRY=$((RETRY+1))
    sleep $RETRY_INTERVAL
done

if [ $RETRY -eq $MAX_RETRIES ]; then
    echo "  ❌ 健康检查失败！"
    echo "  📋 容器日志 (最后 20 行):"
    docker logs --tail 20 "feige-backend-$TARGET" 2>/dev/null || true
    echo ""
    echo "  🔄 自动回滚: 保持 $ACTIVE 环境运行，停止 $TARGET 环境"
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "$COMPOSE_OVERRIDE" stop "backend-$TARGET" "admin-$TARGET" 2>/dev/null || true
    echo "❌ 部署失败，已回滚。手动回滚命令: ./scripts/blue-green-rollback.sh $ACTIVE"
    exit 1
fi

# Step 6: 切换 Nginx upstream
echo "🔄 [6/8] 切换 Nginx upstream 到 $TARGET..."

# 备份当前配置
cp "$NGINX_CONF" "${NGINX_CONF}.bak"

# 仅替换 upstream backend_active 和 admin_active 块中的 server 行
# 不能用全局 sed 替换，否则会误改 backend_blue/backend_green upstream 定义
# 使用 awk 精确匹配 upstream backend_active / admin_active 块内的 server 行
# awk 逻辑: 进入 upstream backend_active 块后设 in_block=1，遇到 } 重置，只替换第一个匹配的 server 行
if [ "$TARGET" = "blue" ]; then
    awk '
        /upstream backend_active[[:space:]]*{/ {in_block=1; next}
        in_block && /^}/ {in_block=0; next}
        in_block && /server[[:space:]]+backend-green:8085;/ {sub(/backend-green:8085/,"backend-blue:8083"); in_block=0}
        {print}
    ' "$NGINX_CONF" > "${NGINX_CONF}.tmp"
    mv "${NGINX_CONF}.tmp" "$NGINX_CONF"
    awk '
        /upstream admin_active[[:space:]]*{/ {in_block=1; next}
        in_block && /^}/ {in_block=0; next}
        in_block && /server[[:space:]]+admin-green:80;/ {sub(/admin-green:80/,"admin-blue:80"); in_block=0}
        {print}
    ' "$NGINX_CONF" > "${NGINX_CONF}.tmp"
    mv "${NGINX_CONF}.tmp" "$NGINX_CONF"
else
    awk '
        /upstream backend_active[[:space:]]*{/ {in_block=1; next}
        in_block && /^}/ {in_block=0; next}
        in_block && /server[[:space:]]+backend-blue:8083;/ {sub(/backend-blue:8083/,"backend-green:8085"); in_block=0}
        {print}
    ' "$NGINX_CONF" > "${NGINX_CONF}.tmp"
    mv "${NGINX_CONF}.tmp" "$NGINX_CONF"
    awk '
        /upstream admin_active[[:space:]]*{/ {in_block=1; next}
        in_block && /^}/ {in_block=0; next}
        in_block && /server[[:space:]]+admin-blue:80;/ {sub(/admin-blue:80/,"admin-green:80"); in_block=0}
        {print}
    ' "$NGINX_CONF" > "${NGINX_CONF}.tmp"
    mv "${NGINX_CONF}.tmp" "$NGINX_CONF"
fi

# 验证配置修改成功 — 检查 backend_active 块中是否包含目标 server
if ! awk '
    /upstream backend_active[[:space:]]*{/ {in_block=1; next}
    in_block && /^}/ {in_block=0}
    in_block && /server[[:space:]]+backend-'"$TARGET"':'"$TARGET_PORT"';/ {found=1}
    END {exit found?0:1}
' "$NGINX_CONF"; then
    echo "  ❌ Nginx 配置修改失败！恢复备份"
    cp "${NGINX_CONF}.bak" "$NGINX_CONF"
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "$COMPOSE_OVERRIDE" stop "backend-$TARGET" "admin-$TARGET" 2>/dev/null || true
    echo "❌ 部署失败，已回滚。"
    exit 1
fi

# Reload Nginx
echo "  🔍 验证 Nginx 配置..."
if ! docker exec feige-nginx nginx -t 2>&1; then
    echo "  ❌ Nginx 配置测试失败！恢复备份"
    cp "${NGINX_CONF}.bak" "$NGINX_CONF"
    docker exec feige-nginx nginx -s reload 2>/dev/null || true
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "$COMPOSE_OVERRIDE" stop "backend-$TARGET" "admin-$TARGET" 2>/dev/null || true
    echo "❌ 部署失败，已回滚。"
    exit 1
fi

docker exec feige-nginx nginx -s reload
echo "  ✅ Nginx 已切换到 $TARGET"

# Step 7: 切换后验证
echo "🔍 [7/8] 切换后服务验证..."
sleep 3

# 验证后端健康（直连目标端口）
VERIFY_SUCCESS=true

if curl -sf "http://localhost:$TARGET_PORT$HEALTH_CHECK_PATH" > /dev/null 2>&1; then
    echo "  ✅ 后端 $TARGET 环境健康"
else
    echo "  ⚠️ 后端 $TARGET 环境健康检查未通过"
    VERIFY_SUCCESS=false
fi

# 验证 Nginx 是否正确代理到新环境
# 蓝绿部署中 Nginx 监听 80 和 443 端口，不监听 8082
NGINX_HEALTH_80=$(curl -sf -o /dev/null -w "%{http_code}" "http://localhost:80/v1/content/list" 2>/dev/null || echo "000")
if [ "$NGINX_HEALTH_80" = "200" ] || [ "$NGINX_HEALTH_80" = "401" ]; then
    echo "  ✅ Nginx 代理正常 (HTTP $NGINX_HEALTH_80)"
else
    echo "  ⚠️ Nginx 代理可能异常 (HTTP $NGINX_HEALTH_80)"
    VERIFY_SUCCESS=false
fi

# 同时验证 HTTPS 端口（如果证书已配置）
NGINX_HEALTH_443=$(curl -sfk -o /dev/null -w "%{http_code}" "https://localhost:443/v1/content/list" 2>/dev/null || echo "000")
if [ "$NGINX_HEALTH_443" = "200" ] || [ "$NGINX_HEALTH_443" = "401" ]; then
    echo "  ✅ Nginx HTTPS 代理正常 (HTTP $NGINX_HEALTH_443)"
fi

if [ "$VERIFY_SUCCESS" = false ]; then
    echo "  ❌ 切换后验证失败！自动回滚到 $ACTIVE"
    cp "${NGINX_CONF}.bak" "$NGINX_CONF"
    docker exec feige-nginx nginx -t && docker exec feige-nginx nginx -s reload
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "$COMPOSE_OVERRIDE" stop "backend-$TARGET" "admin-$TARGET" 2>/dev/null || true
    echo "❌ 部署失败，已自动回滚到 $ACTIVE。"
    exit 1
fi

# Step 8: 清理旧环境
echo "🧹 [8/8] 保留 $ACTIVE 环境用于回滚 (10 分钟后自动清理)..."
echo "  回滚命令: ./scripts/blue-green-rollback.sh $ACTIVE"

# INFRA-DEPLOY-02修复: 使用 nohup + disown 确保子 shell 不会成为孤儿进程
# 10 分钟后自动清理旧环境
nohup bash -c "
    sleep 600
    # BUG-12修复: 停止的是旧环境的独立 service（backend-\$ACTIVE / admin-\$ACTIVE），
    # 不再误停新环境
    docker compose -f \"$COMPOSE_FILE\" -f \"$BLUE_GREEN_BASE\" -f \"$ACTIVE_OVERRIDE\" stop \"backend-$ACTIVE\" \"admin-$ACTIVE\" 2>/dev/null
    echo '  ✅ 旧环境 $ACTIVE 已自动清理'
" > /tmp/feige-cleanup-$ACTIVE.log 2>&1 &
disown $!

echo ""
echo "=========================================="
echo "  ✅ 蓝绿部署成功!"
echo "  $ACTIVE → $TARGET"
echo "  健康检查: http://localhost:$TARGET_PORT$HEALTH_CHECK_PATH"
echo "=========================================="
