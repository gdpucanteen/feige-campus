#!/bin/bash
# ============================================
# M3/BUG-22修复: 创建 Elasticsearch 应用角色 + 应用用户 feige_app
#
# BUG-22 背景: 原用法 `curl -d @create_es_user.json` 提交 JSON 文件时，
# 文件内的 ${ES_APP_PASSWORD} 不会被 shell 展开，ES 用户密码会被设置为
# 字面量字符串 "${ES_APP_PASSWORD}"，与应用实际配置永远不一致（连接必 401）。
#
# 现改为: 本脚本读取同目录 create_es_user.json / create_es_role.json 模板，
# 用 bash 原生替换注入真实密码后提交（无需额外安装 envsubst/gettext）。
#
# 用法 1（宿主机直连，ES_URI 默认 https://localhost:9200）:
#   set -a; source .env; set +a
#   ./docker/elasticsearch/create_es_user.sh
#
# 用法 2（生产 compose 下 9200 仅在容器网络内暴露，在 ES 容器内执行，
#         ES 镜像内置 curl）:
#   docker compose cp docker/elasticsearch/create_es_user.sh elasticsearch:/tmp/
#   docker compose exec -T -e ES_PASSWORD -e ES_APP_PASSWORD elasticsearch sh /tmp/create_es_user.sh
#
# 注意: 密码值不要包含双引号/反斜杠等 JSON 特殊字符。
# ============================================
set -euo pipefail

: "${ES_PASSWORD:?必须配置ES_PASSWORD环境变量（elastic 用户密码）}"
: "${ES_APP_PASSWORD:?必须配置ES_APP_PASSWORD环境变量（feige_app 用户密码）}"
ES_URI="${ES_URI:-https://localhost:9200}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

role_body="$(cat "$SCRIPT_DIR/create_es_role.json")"
user_template="$(cat "$SCRIPT_DIR/create_es_user.json")"
user_body="${user_template//\$\{ES_APP_PASSWORD\}/$ES_APP_PASSWORD}"

echo "[1/2] 创建角色 feige_app_role ..."
curl -skf -u "elastic:${ES_PASSWORD}" -H 'Content-Type: application/json' \
  -X PUT "${ES_URI}/_security/role/feige_app_role" -d "$role_body"
echo ""

echo "[2/2] 创建用户 feige_app ..."
curl -skf -u "elastic:${ES_PASSWORD}" -H 'Content-Type: application/json' \
  -X PUT "${ES_URI}/_security/user/feige_app" -d "$user_body"
echo ""

echo "feige_app 用户创建完成（密码来自 ES_APP_PASSWORD 环境变量）。"
