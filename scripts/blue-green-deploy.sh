#!/bin/bash
# 肥哥校园 — 蓝绿部署脚本
# 用法: ./scripts/blue-green-deploy.sh [blue|green]
#
# 流程:
# 1. 确定当前活跃环境 (blue/green)
# 2. 确保 Nginx 使用蓝绿配置
# 3. 启动非活跃环境
# 4. 等待健康检查通过
# 5. 切换 Nginx upstream 到新环境
# 6. 保留旧环境 10 分钟用于回滚

set -e

COMPOSE_FILE="/opt/feige-campus/docker-compose.yml"
BLUE_GREEN_BASE="/opt/feige-campus/docker-compose.blue-green-base.yml"
NGINX_CONF="/opt/feige-campus/docker/nginx/nginx-blue-green.conf"
BACKEND_BLUE_PORT=8083
BACKEND_GREEN_PORT=8085

# 确定目标环境
TARGET=${1:-}
if [ -z "$TARGET" ]; then
    # 自动检测: 检查 Nginx 配置中哪个环境是活跃的
    if grep -q 'backend-blue:8083' "$NGINX_CONF" 2>/dev/null; then
        TARGET="green"
    else
        TARGET="blue"
    fi
fi

ACTIVE=$([ "$TARGET" = "blue" ] && echo "green" || echo "blue")
COMPOSE_OVERRIDE="/opt/feige-campus/docker-compose.${TARGET}.yml"
TARGET_PORT=$([ "$TARGET" = "blue" ] && echo $BACKEND_BLUE_PORT || echo $BACKEND_GREEN_PORT)

echo "=========================================="
echo "  肥哥校园蓝绿部署"
echo "  当前活跃: $ACTIVE"
echo "  部署目标: $TARGET (port $TARGET_PORT)"
echo "=========================================="

# Step 1: 拉取最新代码
echo "📦 [1/7] 拉取最新代码..."
cd /opt/feige-campus
git pull origin main

# Step 2: 拉取最新镜像
echo "🐳 [2/7] 拉取最新 Docker 镜像..."
docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" pull

# Step 3: 确保 Nginx 使用蓝绿配置
echo "🔧 [3/7] 检查 Nginx 蓝绿配置..."
# 检查 nginx 是否在运行且使用蓝绿配置
if ! docker ps --format '{{.Names}}' | grep -q 'feige-nginx'; then
    echo "  → Nginx 未运行, 启动所有基础服务..."
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" up -d
elif ! docker exec feige-nginx cat /etc/nginx/nginx.conf | grep -q 'backend_active'; then
    echo "  → Nginx 未使用蓝绿配置, 切换中..."
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" up -d --no-deps nginx
    sleep 3
fi
echo "  ✅ Nginx 蓝绿配置已就绪"

# Step 4: 启动目标环境
echo "🚀 [4/7] 启动 $TARGET 环境..."
docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "$COMPOSE_OVERRIDE" up -d --build --no-deps backend admin

# Step 5: 等待健康检查
echo "🏥 [5/7] 等待 $TARGET 环境健康检查 (port $TARGET_PORT)..."

MAX_RETRIES=30
RETRY=0
while [ $RETRY -lt $MAX_RETRIES ]; do
    if curl -sf "http://localhost:$TARGET_PORT/actuator/health" > /dev/null 2>&1; then
        echo "  ✅ 健康检查通过 (attempt $((RETRY+1)))"
        break
    fi
    RETRY=$((RETRY+1))
    echo "  ⏳ 等待中... (attempt $RETRY/$MAX_RETRIES)"
    sleep 5
done

if [ $RETRY -eq $MAX_RETRIES ]; then
    echo "  ❌ 健康检查失败！回滚: 保持 $ACTIVE 环境运行"
    docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "$COMPOSE_OVERRIDE" down --remove-orphans
    echo "❌ 部署失败，已回滚。手动回滚命令: ./scripts/blue-green-rollback.sh $ACTIVE"
    exit 1
fi

# Step 6: 切换 Nginx upstream
echo "🔄 [6/7] 切换 Nginx upstream 到 $TARGET..."

# 备份当前配置
cp "$NGINX_CONF" "${NGINX_CONF}.bak"

# 替换 upstream backend_active 和 admin_active 中的 server 地址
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

# Step 7: 清理旧环境
echo "🧹 [7/7] 保留 $ACTIVE 环境用于回滚 (10 分钟后自动清理)..."
echo "  回滚命令: ./scripts/blue-green-rollback.sh $ACTIVE"

# 10 分钟后自动清理旧环境
(sleep 600 && docker compose -f "$COMPOSE_FILE" -f "$BLUE_GREEN_BASE" -f "/opt/feige-campus/docker-compose.${ACTIVE}.yml" down --remove-orphans 2>/dev/null && echo "  ✅ 旧环境 $ACTIVE 已自动清理") &

echo ""
echo "=========================================="
echo "  ✅ 蓝绿部署成功!"
echo "  $ACTIVE → $TARGET"
echo "=========================================="
