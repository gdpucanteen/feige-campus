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

# 闸门判据：/etc/nginx/gate/write-enabled 存在 = 允许写入。
# 停写 = 删除该文件 + nginx -s reload；GET/HEAD 读路径不受影响。
set $v2_gate_state "open";
set $v2_gate_block "";
if (!-f /etc/nginx/gate/write-enabled) {
    set $v2_gate_state "frozen";
    set $v2_gate_block "${v2_gate_block}F";
}
if ($v2_is_write) {
    set $v2_gate_block "${v2_gate_block}W";
}
if ($v2_gate_block = "WF") {
    # 10007 = ErrorCode.WRITE_FROZEN；客户端只能退避重试，不得改写请求
    return 503 '{"code":10007,"errorCode":"WRITE_FROZEN","message":"系统冻结写入中，请稍后重试","retryable":true,"traceId":"$request_id"}';
}

add_header X-V2-Write-Gate $v2_gate_state always;
