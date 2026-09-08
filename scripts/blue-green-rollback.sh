#!/bin/bash
# 肥哥校园 — 蓝绿回滚脚本
# 用法: ./scripts/blue-green-rollback.sh [blue|green]
#
# 回滚流程:
# 1. 确定回滚目标环境 (默认: 上次部署前的环境)
# 2. 验证回滚目标环境健康状态
# 3. 切换 Nginx upstream 回旧环境
# 4. 停止当前(失败)环境
# 5. 最终验证
#
# G-2修复: 完善自动检测和健康检查

set -euo pipefail

# G-2修复: 自动检测项目根目录
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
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

# 确定回滚目标
TARGET=${1:-}
if [ -z "$TARGET" ]; then
    # 自动检测: 从 Nginx 配置中 backend_active upstream 块读取当前活跃环境
    # 不能用全局 grep，因为 backend_blue/backend_green upstream 定义中也包含相同的 server 行
    ACTIVE_SERVER=$(awk '
        /upstream backend_active[[:space:]]*{/ {in_block=1; next}
        in_block && /^}/ {in_block=0}
        in_block && /server[[:space:]]+backend-blue:8083;/ {print "blue"}
        in_block && /server[[:space:]]+backend-green:8085;/ {print "green"}
    ' "$NGINX_CONF" 2>/dev/null)
    if [ "$ACTIVE_SERVER" = "green" ]; then
        # 当前是 Green 活跃, 回滚到 Blue
        TARGET="blue"
    elif [ "$ACTIVE_SERVER" = "blue" ]; then
        # 当前是 Blue 活跃, 回滚到 Green
        TARGET="green"
    else
        # 配置读取失败, 检查容器状态
        if docker ps --format '{{.Names}}' | grep -q 'feige-backend-blue'; then
            if docker ps --format '{{.Names}}' | grep -q 'feige-backend-green'; then
                TARGET="blue"
            else
                echo "❌ 只有 Blue 在运行, 无需回滚"
                exit 0
            fi
        elif docker ps --format '{{.Names}}' | grep -q 'feige-backend-green'; then
            TARGET="green"
        else
            echo "❌ 没有环境在运行, 无法回滚"
            exit 1
        fi
    fi
fi

ACTIVE=$([ "$TARGET" = "blue" ] && echo "green" || echo "blue")
COMPOSE_OVERRIDE="$PROJECT_ROOT/docker-compose.${TARGET}.yml"
ACTIVE_OVERRIDE="$PROJECT_ROOT/docker-compose.${ACTIVE}.yml"
TARGET_PORT=$([ "$TARGET" = "blue" ] && echo $BACKEND_BLUE_PORT || echo $BACKEND_GREEN_PORT)

echo "=========================================="
echo "  肥哥校园蓝绿回滚"
echo "  当前(失败): $ACTIVE"
echo "  回滚到: $TARGET"
echo "  项目路径: $PROJECT_ROOT"
echo "=========================================="

# Step 1: 验证回滚目标环境是否在运行
echo "🔍 [1/5] 验证 $TARGET 环境是否在运行..."
if ! docker ps --format '{{.Names}}' | grep -q "feige-backend-$TARGET"; then
    echo "  ⚠️ $TARGET 环境未运行, 尝试启动..."
    # BUG-12修复: 目标环境为独立 service（backend-blue|green / admin-blue|green）
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "$COMPOSE_OVERRIDE" up -d --no-deps "backend-$TARGET" "admin-$TARGET"

    echo "  ⏳ 等待 $TARGET 环境启动..."
    RETRY=0
    while [ $RETRY -lt $MAX_RETRIES ]; do
        HEALTH_RESPONSE=$(curl -sf "http://localhost:$TARGET_PORT$HEALTH_CHECK_PATH" 2>/dev/null || echo "")
        if [ -n "$HEALTH_RESPONSE" ] && echo "$HEALTH_RESPONSE" | grep -q '"status":"UP"'; then
            echo "  ✅ $TARGET 环境健康检查通过 (attempt $((RETRY+1))/$MAX_RETRIES)"
            break
        fi
        RETRY=$((RETRY+1))
        echo "  ⏳ 等待中... ($RETRY/$MAX_RETRIES)"
        sleep $RETRY_INTERVAL
    done
    if [ $RETRY -eq $MAX_RETRIES ]; then
        echo "  ❌ $TARGET 环境也无法启动! 请检查日志"
        echo "  📋 容器日志 (最后 20 行):"
        docker logs --tail 20 "feige-backend-$TARGET" 2>/dev/null || true
        exit 1
    fi
else
    echo "  ✅ $TARGET 环境正在运行"

    # 验证健康状态
    HEALTH_RESPONSE=$(curl -sf "http://localhost:$TARGET_PORT$HEALTH_CHECK_PATH" 2>/dev/null || echo "")
    if [ -n "$HEALTH_RESPONSE" ] && echo "$HEALTH_RESPONSE" | grep -q '"status":"UP"'; then
        echo "  ✅ $TARGET 环境健康状态正常"
    else
        echo "  ⚠️ $TARGET 环境健康检查未通过, 但仍尝试回滚..."
    fi
fi

# Step 2: 切换 Nginx upstream 回 $TARGET
echo "🔄 [2/5] 切换 Nginx upstream 到 $TARGET..."

# 备份当前配置
cp "$NGINX_CONF" "${NGINX_CONF}.bak"

# 仅替换 upstream backend_active 和 admin_active 块中的 server 行
# 使用 awk 精确匹配，避免误改 backend_blue/backend_green upstream 定义
# awk 逻辑: 进入 upstream 块后设 in_block=1，遇到 } 重置，只替换第一个匹配的 server 行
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
    exit 1
fi

# 验证 Nginx 配置并 Reload
echo "  🔍 验证 Nginx 配置..."
if ! docker exec feige-nginx nginx -t 2>&1; then
    echo "  ❌ Nginx 配置测试失败！恢复备份"
    cp "${NGINX_CONF}.bak" "$NGINX_CONF"
    docker exec feige-nginx nginx -s reload 2>/dev/null || true
    exit 1
fi

docker exec feige-nginx nginx -s reload
echo "  ✅ Nginx 已切换到 $TARGET"

# Step 3: 停止失败环境
echo "🧹 [3/5] 停止 $ACTIVE 环境..."
# BUG-12修复: 停止的是失败环境的独立 service，不影响回滚目标
docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "$ACTIVE_OVERRIDE" stop "backend-$ACTIVE" "admin-$ACTIVE" 2>/dev/null || true
echo "  ✅ $ACTIVE 环境已停止"

# Step 4: 最终验证
echo "✅ [4/5] 最终验证..."
sleep 5
HEALTH_RESPONSE=$(curl -sf "http://localhost:$TARGET_PORT$HEALTH_CHECK_PATH" 2>/dev/null || echo "")
if [ -n "$HEALTH_RESPONSE" ] && echo "$HEALTH_RESPONSE" | grep -q '"status":"UP"'; then
    echo "  ✅ $TARGET 环境健康"
else
    echo "  ⚠️ $TARGET 环境健康检查未通过, 请检查"
    echo "  📋 容器日志 (最后 20 行):"
    docker logs --tail 20 "feige-backend-$TARGET" 2>/dev/null || true
fi

# Step 5: 输出总结
echo "📊 [5/5] 部署状态总结"
echo "  当前活跃环境: $TARGET"
echo "  后端端口: $TARGET_PORT"
echo "  健康检查: http://localhost:$TARGET_PORT$HEALTH_CHECK_PATH"
echo "  Nginx 配置备份: ${NGINX_CONF}.bak"

echo ""
echo "=========================================="
echo "  ✅ 蓝绿回滚成功!"
echo "  $ACTIVE → $TARGET"
echo "=========================================="
