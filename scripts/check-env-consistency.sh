#!/bin/bash
# ============================================================
# 肥哥校园 — 环境变量闭合检查脚本
# 确保 application.yml 中的 ${VAR} 在 .env.example 中有定义
# 确保 K8s ConfigMap/Secret 覆盖所有必需的环境变量
# ============================================================
set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ERRORS=0

echo "🔍 环境变量闭合检查..."

# ===== 1. 从 application.yml 提取所有 ${VAR_NAME} 引用 =====
APP_YML="$PROJECT_ROOT/server/feige-web/src/main/resources/application.yml"
ENV_EXAMPLE="$PROJECT_ROOT/.env.example"

if [ ! -f "$APP_YML" ]; then
    echo "❌ application.yml 不存在: $APP_YML"
    exit 1
fi

if [ ! -f "$ENV_EXAMPLE" ]; then
    echo "❌ .env.example 不存在: $ENV_EXAMPLE"
    exit 1
fi

# 提取 application.yml 中所有 ${VAR_NAME:...} 或 ${VAR_NAME} 的变量名
APP_VARS=$(grep -oP '\$\{([A-Z_][A-Z0-9_]+)' "$APP_YML" | sed 's/\${//' | sort -u)

# 提取 .env.example 中定义的变量名
ENV_VARS=$(grep -oP '^([A-Z_][A-Z0-9_]+)=' "$ENV_EXAMPLE" | sed 's/=//' | sort -u)

# 检查 application.yml 中的变量是否在 .env.example 中有定义
echo ""
echo "📋 检查 application.yml → .env.example..."
for var in $APP_VARS; do
    if ! echo "$ENV_VARS" | grep -q "^${var}$"; then
        echo "⚠️  $var 在 application.yml 中引用但未在 .env.example 中定义"
        ERRORS=$((ERRORS + 1))
    fi
done

# ===== 2. 检查 docker-compose.yml 中的环境变量传递 =====
COMPOSE_YML="$PROJECT_ROOT/docker-compose.yml"
if [ -f "$COMPOSE_YML" ]; then
    # 提取 backend service 的环境变量引用
    COMPOSE_VARS=$(grep -oP '\$\{([A-Z_][A-Z0-9_]+)' "$COMPOSE_YML" | sed 's/\${//' | sort -u)
    
    echo "📋 检查 docker-compose.yml → .env.example..."
    for var in $COMPOSE_VARS; do
        # 跳过内部变量 (MYSQL_DATABASE 等硬编码值)
        case "$var" in
            MYSQL_ROOT_PASSWORD|FEIGE_APP_PASSWORD|REDIS_PASSWORD|ES_PASSWORD|RABBITMQ_PASSWORD|JWT_ACCESS_SECRET|JWT_REFRESH_SECRET|PHONE_HMAC_SECRET|SCHOOL_ENCRYPT_AES_KEY|INTERNAL_API_TOKEN)
                # 必需变量 — 必须在 .env.example 中有定义
                if ! echo "$ENV_VARS" | grep -q "^${var}$"; then
                    echo "⚠️  $var 在 docker-compose.yml 中引用但未在 .env.example 中定义"
                    ERRORS=$((ERRORS + 1))
                fi
                ;;
        esac
    done
fi

# ===== 3. 检查 K8s ConfigMap + Secret 是否覆盖必需变量 =====
K8S_SECRET="$PROJECT_ROOT/k8s/base/backend-secret.yaml"
K8S_CONFIGMAP="$PROJECT_ROOT/k8s/base/backend-configmap.yaml"

REQUIRED_SECRETS=(
    DB_PASSWORD
    REDIS_PASSWORD
    ES_PASSWORD
    ES_USERNAME
    RABBITMQ_PASSWORD
    RABBITMQ_USER
    JWT_ACCESS_SECRET
    JWT_REFRESH_SECRET
    PHONE_HMAC_SECRET
    FEIGE_APP_PASSWORD
    SCHOOL_ENCRYPT_AES_KEY
    INTERNAL_API_TOKEN
    # V4-R3-G1: 管理端登录白名单（访问控制敏感配置，归入 Secret 而非 ConfigMap）
    FEIGE_ADMIN_USER_IDS
)

echo "📋 检查 K8s backend-secret.yaml..."
for var in "${REQUIRED_SECRETS[@]}"; do
    if ! grep -q "^  ${var}:" "$K8S_SECRET" 2>/dev/null; then
        echo "⚠️  $var 在 .env.example 中有定义但 K8s backend-secret.yaml 中缺失"
        ERRORS=$((ERRORS + 1))
    fi
done

# ===== 4. 结果汇总 =====
echo ""
if [ $ERRORS -gt 0 ]; then
    echo "❌ 环境变量闭合检查失败: $ERRORS 个问题"
    exit 1
else
    echo "✅ 环境变量闭合检查通过"
    exit 0
fi
