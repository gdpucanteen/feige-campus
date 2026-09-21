#!/bin/sh
# ============================================
# 渲染 RabbitMQ 的"账号定义"文件（compose 服务 mq-definitions 的一次性入口）
#
# 为什么需要这一步（本机 rabbitmq:3.13-management-alpine 实测，静态检查看不到）：
#   rabbitmq.conf 里设了 load_definitions ⇒ broker 播种阶段直接跳过默认账号，
#   日志原话 "Will not seed default virtual host and user: have definitions to load..."
#   ⇒ RABBITMQ_DEFAULT_USER / RABBITMQ_DEFAULT_PASS 完全不生效 ⇒ `rabbitmqctl list_users` 零用户
#   ⇒ 后端连 AMQP 被拒（`PLAIN login refused: user 'feige_v2' - invalid credentials`）
#   ⇒ readiness 分组里的 rabbit 探针 DOWN ⇒ /api/v2/health/ready 永远 503（切换第 5 步永不放行）。
#   而 compose 的 `config -q`、`up -d` 退出码、`rabbitmq-diagnostics ping` 全绿。
#
# 分工：仓库里的 definitions.json 仍是**拓扑**唯一事实来源（只读绑定成 10-topology.json），
#       本脚本只产出账号那一份（20-users.json），口令只从环境变量来，不进 Git、不进镜像。
#
# 权限刻意不含 configure：V2 应用不声明拓扑（见 V2EventConsumerConfiguration 的注释），
# 只需要 publish 与 consume。
# ============================================
set -eu

: "${RABBITMQ_USER:?RABBITMQ_USER 未注入}"
: "${RABBITMQ_PASSWORD:?RABBITMQ_PASSWORD 未注入}"
OUT_DIR="${RABBITMQ_DEFINITIONS_DIR:-/definitions}"
VHOST="${RABBITMQ_VHOST:-/}"

# JSON 字符串里只有 \ 与 " 必须转义；口令含控制字符时不在此脚本职责内（compose 层就该拒绝）。
ESCAPED_PASSWORD=$(printf '%s' "$RABBITMQ_PASSWORD" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g')
ESCAPED_USER=$(printf '%s' "$RABBITMQ_USER" | sed -e 's/\\/\\\\/g' -e 's/"/\\"/g')

if [ ! -d "$OUT_DIR" ]; then
    echo "FATAL: 输出目录不存在：$OUT_DIR（应为 mq-definitions 与 rabbitmq 共享的卷）" >&2
    exit 1
fi

TARGET="$OUT_DIR/20-users.json"
TMP="$OUT_DIR/.20-users.json.tmp"
# 先写临时文件再 rename：broker 若在渲染中途读到半成品，会以"拓扑未加载"继续启动（更糟的是它照样 healthy）。
cat > "$TMP" <<JSON
{
  "users": [
    { "name": "$ESCAPED_USER", "password": "$ESCAPED_PASSWORD", "tags": ["management"] }
  ],
  "permissions": [
    { "user": "$ESCAPED_USER", "vhost": "$VHOST", "configure": "", "write": ".*", "read": ".*" }
  ]
}
JSON

# 属主必须是 broker 进程的 uid：本容器以 root 跑，默认写出来是 root:0600，
# 而 broker 节点以 rabbitmq(uid=100，同镜像内 `id -u rabbitmq`) 运行 ⇒ 读不到 ⇒
# **BOOT FAILED: local definition file ... does not exist or cannot be read by the node**
# （这不是我推测的：本机第一次跑这版脚本就是这个报错把节点打死的。
#  好消息是这条失败路径是响的——它直接不启动，不像账号"静默缺失"那一版。）
BROKER_UID="${RABBITMQ_DEFINITIONS_UID:-$(id -u rabbitmq 2>/dev/null || true)}"
if [ -z "$BROKER_UID" ]; then
    echo "FATAL: 取不到 broker 的 uid（本容器里没有 rabbitmq 用户？）。" >&2
    echo "       换镜像后请显式注入 RABBITMQ_DEFINITIONS_UID，否则写出的定义文件节点读不到。" >&2
    exit 1
fi
chmod 0600 "$TMP"
chown "$BROKER_UID" "$TMP"     # 本脚本以 root 跑；失败就直接非零退出（set -e），不静默
mv -f "$TMP" "$TARGET"

# 回读断言：宁可在 up 阶段红，也不要让 broker 起不来后由别人去猜。
OWNER_UID=$(ls -ln "$TARGET" | awk '{print $3}')
MODE=$(ls -l "$TARGET" | awk '{print $1}')
if [ "$OWNER_UID" != "$BROKER_UID" ]; then
    echo "FATAL: $TARGET 属主是 uid=$OWNER_UID，而节点以 uid=$BROKER_UID 运行 ⇒ 定义读不到会让 BOOT FAILED" >&2
    exit 1
fi

echo "已渲染 $TARGET：用户 $ESCAPED_USER（vhost $VHOST，write/read 全通、configure 为空）；属主 uid=$OWNER_UID 权限 $MODE"
