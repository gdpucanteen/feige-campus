#!/bin/bash
# ============================================================
# 肥哥校园 — SSL 证书生成脚本 (G-3 修复)
# ============================================================
# 功能:
#   1. 开发环境: 生成自签名 SSL 证书 (docker/nginx/ssl/)
#   2. 生产环境: 使用 Let's Encrypt 申请免费证书
#
# 用法:
#   开发环境: ./scripts/generate-ssl-cert.sh dev
#   生产环境: ./scripts/generate-ssl-cert.sh prod
#
# 前置条件:
#   - 开发: 已安装 openssl
#   - 生产: 已安装 certbot, 域名已解析到服务器
# ============================================================

set -euo pipefail

MODE="${1:-dev}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
SSL_DIR="$PROJECT_ROOT/docker/nginx/ssl"

# SSL 证书文件名（与 nginx.conf 中配置一致）
CERT_FILE="$SSL_DIR/fullchain.pem"
KEY_FILE="$SSL_DIR/privkey.pem"

# 域名列表
DOMAINS="admin.feige-campus.com,api.feige-campus.com"

echo "=========================================="
echo "  肥哥校园 SSL 证书生成"
echo "  模式: $MODE"
echo "  SSL 目录: $SSL_DIR"
echo "=========================================="

# 创建 SSL 目录
mkdir -p "$SSL_DIR"

if [ "$MODE" = "dev" ]; then
    # ============================================================
    # 开发环境: 自签名证书
    # ============================================================
    echo ""
    echo "🔐 [开发环境] 生成自签名 SSL 证书..."

    # 检查 openssl 是否安装
    if ! command -v openssl > /dev/null 2>&1; then
        echo "❌ openssl 未安装，请先安装:"
        echo "  Ubuntu/Debian: apt install openssl"
        echo "  macOS: brew install openssl"
        echo "  Windows: 下载 https://slproweb.com/products/Win32OpenSSL.html"
        exit 1
    fi

    # 生成 RSA 私钥 (2048位)
    echo "  📝 生成 RSA 私钥..."
    openssl genrsa -out "$KEY_FILE" 2048

    # 生成自签名证书 (365天有效期)
    echo "  📝 生成自签名证书 (365天)..."
    # 使用 -subj 避免交互输入
    # SAN (Subject Alternative Name) 包含所有域名
    cat > /tmp/feige-ssl-san.cnf <<EOF
[req]
distinguished_name = req_distinguished_name
req_extensions = v3_req
prompt = no

[req_distinguished_name]
C = CN
ST = Guangdong
L = Guangzhou
O = Feige Campus
OU = Development
CN = admin.feige-campus.com

[v3_req]
keyUsage = keyEncipherment, dataEncipherment
extendedKeyUsage = serverAuth
subjectAltName = @alt_names

[alt_names]
DNS.1 = admin.feige-campus.com
DNS.2 = api.feige-campus.com
DNS.3 = localhost
IP.1 = 127.0.0.1
EOF

    openssl req -new -x509 -key "$KEY_FILE" -out "$CERT_FILE" \
        -days 365 -config /tmp/feige-ssl-san.cnf \
        -extensions v3_req

    rm -f /tmp/feige-ssl-san.cnf

    # 验证证书
    echo "  🔍 证书信息:"
    openssl x509 -in "$CERT_FILE" -noout -subject -dates -issuer

    echo ""
    echo "  ✅ 自签名证书生成完成"
    echo "  📄 证书: $CERT_FILE"
    echo "  🔑 私钥: $KEY_FILE"
    echo ""
    echo "  ⚠️ 自签名证书仅用于开发环境！"
    echo "  浏览器会提示不安全，选择「继续前往」即可。"

elif [ "$MODE" = "prod" ]; then
    # ============================================================
    # 生产环境: Let's Encrypt 证书
    # ============================================================
    echo ""
    echo "🔐 [生产环境] 使用 Let's Encrypt 申请证书..."

    # 检查 certbot 是否安装
    if ! command -v certbot > /dev/null 2>&1; then
        echo "❌ certbot 未安装，请先安装:"
        echo "  Ubuntu/Debian: apt install certbot"
        echo "  CentOS/RHEL: dnf install certbot"
        exit 1
    fi

    # 检查端口 80 是否可用 (Let's Encrypt 需要验证)
    echo "  ⚠️ 确保以下条件已满足:"
    echo "  1. 域名已解析到本服务器 IP"
    echo "  2. 端口 80 可用 (Let's Encrypt HTTP 验证)"
    echo "  3. Nginx 已停止或端口 80 未被占用"
    echo ""
    # 修复: 在 set -euo pipefail 下 read 可能失败，先临时关闭 pipefail
    set +e
    read -p "是否继续? (yes/no): " CONFIRM
    set -e
    if [ "$CONFIRM" != "yes" ]; then
        echo "已取消"
        exit 0
    fi

    # 停止 Nginx 释放 80 端口
    echo "  🛑 停止 Nginx..."
    docker stop feige-nginx 2>/dev/null || true

    # 申请证书
    echo "  📝 申请证书 (standalone 模式)..."
    certbot certonly --standalone \
        -d admin.feige-campus.com \
        -d api.feige-campus.com \
        --email admin@feige-campus.com \
        --agree-tos \
        --no-eff-email \
        --non-interactive

    # Let's Encrypt 证书路径
    LE_CERT="/etc/letsencrypt/live/admin.feige-campus.com/fullchain.pem"
    LE_KEY="/etc/letsencrypt/live/admin.feige-campus.com/privkey.pem"

    # 复制证书到 Nginx SSL 目录
    echo "  📋 复制证书到 $SSL_DIR..."
    cp "$LE_CERT" "$CERT_FILE"
    cp "$LE_KEY" "$KEY_FILE"

    # 设置权限
    chmod 644 "$CERT_FILE"
    chmod 600 "$KEY_FILE"

    # 启动 Nginx
    echo "  🚀 启动 Nginx..."
    docker start feige-nginx 2>/dev/null || true

    # 设置自动续期 CronJob
    echo "  ⏰ 设置自动续期 CronJob..."
    # Let's Encrypt 证书有效期 90 天，建议每 60 天续期
    # 修复: 使用双引号包裹 --post-hook，内部用双引号转义避免嵌套问题
    RENEW_HOOK="cp /etc/letsencrypt/live/admin.feige-campus.com/fullchain.pem $SSL_DIR/fullchain.pem && cp /etc/letsencrypt/live/admin.feige-campus.com/privkey.pem $SSL_DIR/privkey.pem && docker exec feige-nginx nginx -s reload"
    CRON_LINE="0 3 1 */2 * certbot renew --quiet --post-hook \"$RENEW_HOOK\""
    (crontab -l 2>/dev/null | grep -v "feige-ssl-renew" || true; echo "$CRON_LINE # feige-ssl-renew") | crontab -

    echo "  ✅ Let's Encrypt 证书申请完成"
    echo "  📄 证书: $CERT_FILE"
    echo "  🔑 私钥: $KEY_FILE"
    echo "  ⏰ 自动续期: 每两个月 1 号凌晨 3 点"

else
    echo "❌ 未知模式: $MODE"
    echo "用法: $0 [dev|prod]"
    exit 1
fi

echo ""
echo "=========================================="
echo "  ✅ SSL 证书生成完成!"
echo "=========================================="
