# V2 API location 公共前置块：限流 + 写闸门 + 响应头
# ---------------------------------------------------------------------------
# 被 nginx.conf 的 location /api/v2/ 与 location ~ ^/api/v2/media/[^/]+/bytes$ include。
# 抽成公共文件的理由：媒体字节上传在 :8080（mini-h5.conf）放行 200m 后要回环到 :443
# 本入口，而本入口必须为同一路径**再放行一次**（http 级是 20m，回环转发会按新 location
# 的继承值重新校验 body）。于是"限流 + 停写闸门"这套判据要在两处各写一遍——抄漏一处
# 就等于该路径绕过闸门或绕过限流，且构建期无任何提示，故收成一处。
#
# 不放 proxy_read_timeout / proxy_send_timeout：媒体 location 要 600s、普通 API 要 75s，
# 放进本文件会与调用方 location 的设定在同一上下文重复，nginx -t 直接报
# "directive is duplicate" 起不来（2026-10-14 在 h5-api-loopback.inc 上踩过）。
# 不放 proxy_pass：由调用方自行 include proxy.inc（两个 location 同源同款）。
# ---------------------------------------------------------------------------
limit_req zone=v2_api_limit burst=80 nodelay;
default_type application/json;

# 写入口闸门判据：收在 includes/write-gate.inc（唯一实现）。2026-10-18 审计前这里是内联
# 一小段，而 admin/auth/pay 等 location 各自漏 include —— 停写窗口内管理端写动作照常落库。
# 现在新加写入口只有一条纪律：include write-gate.inc，或写 WRITE-GATE-EXEMPT + 理由。
include /etc/nginx/v2/write-gate.inc;

# 闸门状态响应头（仅 api-gate.inc 加：location 级 add_header 会覆盖 server 级安全头继承，
# 所以 write-gate.inc 刻意不带上这一行，见该文件头注释）。
add_header X-V2-Write-Gate $v2_gate_state always;
