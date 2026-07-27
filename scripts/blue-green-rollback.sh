#!/bin/bash
# 肥哥校园 — 蓝绿回滚脚本
# 用法: ./scripts/blue-green-rollback.sh [blue|green]
#
# 回滚流程:
# 1. 确定回滚目标环境 (默认: 上次部署前的环境)
# 2. 切换 Nginx upstream 回旧环境
# 3. 停止当前(失败)环境
# 4. 验证旧环境健康状态

set -e

COMPOSE_FILE="/opt/feige-campus/docker-compose.yml"
NGINX_CONF="/opt/feige-campus/docker/nginx/nginx-blue-green.conf"
BACKEND_BLUE_PORT=8083
BACKEND_GREEN_PORT=8085

# 确定回滚目标
TARGET=${1:-}
if [ -z "$TARGET" ]; then
    # 自动检测: 如果 blue 在运行则回滚到 blue, 否则回滚到 green
    if docker ps --format '{{.Names}}' | grep -q 'feige-backend-blue'; then
        # Blue 在运行, 检查 green 是否也在
        if docker ps --format '{{.Names}}' | grep -q 'feige-backend-green'; then
            # 两个都在运行, 回滚到 blue (假设 green 是刚部署的)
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

ACTIVE=$([ "$TARGET" = "blue" ] && echo "green" || echo "blue")

echo "=========================================="
echo "  肥哥校园蓝绿回滚"
echo "  当前(失败): $ACTIVE"
echo "  回滚到: $TARGET"
echo "=========================================="

# Step 1: 验证回滚目标环境是否在运行
echo "🔍 [1/4] 验证 $TARGET 环境是否在运行..."
if ! docker ps --format '{{.Names}}' | grep -q "feige-backend-$TARGET"; then
    echo "  ⚠️ $TARGET 环境未运行, 尝试启动..."
    COMPOSE_OVERRIDE="/opt/feige-campus/docker-compose.$TARGET.yml"
    docker compose -f "$COMPOSE_FILE" -f "/opt/feige-campus/docker-compose.blue-green-base.yml" -f "$COMPOSE_OVERRIDE" up -d --no-deps backend admin
    
    TARGET_PORT=$([ "$TARGET" = "blue" ] && echo $BACKEND_BLUE_PORT || echo $BACKEND_GREEN_PORT)
    echo "  ⏳ 等待 $TARGET 环境启动..."
    MAX_RETRIES=30
    RETRY=0
    while [ $RETRY -lt $MAX_RETRIES ]; do
        if curl -sf "http://localhost:$TARGET_PORT/actuator/health" > /dev/null 2>&1; then
            echo "  ✅ $TARGET 环境健康检查通过"
            break
        fi
        RETRY=$((RETRY+1))
        echo "  ⏳ 等待中... ($RETRY/$MAX_RETRIES)"
        sleep 5
    done
    if [ $RETRY -eq $MAX_RETRIES ]; then
        echo "  ❌ $TARGET 环境也无法启动! 请检查日志"
        exit 1
    fi
else
    echo "  ✅ $TARGET 环境正在运行"
    
    # 验证健康状态
    TARGET_PORT=$([ "$TARGET" = "blue" ] && echo $BACKEND_BLUE_PORT || echo $BACKEND_GREEN_PORT)
    if ! curl -sf "http://localhost:$TARGET_PORT/actuator/health" > /dev/null 2>&1; then
        echo "  ⚠️ $TARGET 环境健康检查未通过, 但仍尝试回滚..."
    fi
fi

# Step 2: 切换 Nginx upstream 回 $TARGET
echo "🔄 [2/4] 切换 Nginx upstream 到 $TARGET..."

# 备份当前配置
cp "$NGINX_CONF" "${NGINX_CONF}.bak"

# 替换 upstream backend_active 和 admin_active
if [ "$TARGET" = "blue" ]; then
    sed -i 's/server backend-green:8085;/server backend-blue:8083;/' "$NGINX_CONF"
    sed -i 's/server admin-green:80;/server admin-blue:80;/' "$NGINX_CONF"
else
    sed -i 's/server backend-blue:8083;/server backend-green:8085;/' "$NGINX_CONF"
    sed -i 's/server admin-blue:80;/server admin-green:80;/' "$NGINX_CONF"
fi

# Reload Nginx
docker exec feige-nginx nginx -t && docker exec feige-nginx nginx -s reload
echo "  ✅ Nginx 已切换到 $TARGET"

# Step 3: 停止失败环境
echo "🧹 [3/4] 停止 $ACTIVE 环境..."
docker compose -f "$COMPOSE_FILE" -f "/opt/feige-campus/docker-compose.blue-green-base.yml" -f "/opt/feige-campus/docker-compose.$ACTIVE.yml" down --remove-orphans 2>/dev/null || true
echo "  ✅ $ACTIVE 环境已停止"

# Step 4: 最终验证
echo "✅ [4/4] 最终验证..."
sleep 5
TARGET_PORT=$([ "$TARGET" = "blue" ] && echo $BACKEND_BLUE_PORT || echo $BACKEND_GREEN_PORT)
if curl -sf "http://localhost:$TARGET_PORT/actuator/health" > /dev/null 2>&1; then
    echo "  ✅ $TARGET 环境健康"
else
    echo "  ⚠️ $TARGET 环境健康检查未通过, 请检查"
fi

echo ""
echo "=========================================="
echo "  ✅ 蓝绿回滚成功!"
echo "  $ACTIVE → $TARGET"
echo "=========================================="
