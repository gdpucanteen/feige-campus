# H5 站点（:8080）→ 主 API 入口（:443）的 TLS 回环公共指令
# ---------------------------------------------------------------------------
# 被 conf.d/mini-h5.conf 的 /api/v2/ 相关 location include，避免同一套回环参数在
# 多个 location 里各抄一遍（抄漏一处 = 该路径静默断链，构建期无任何提示）。
#
# 为什么是 :443 而不是直接到 backend：主 API server 块（server_name
# v2-api.feige-campus.com）挂着限流 zone 与停写闸门，H5 必须复用同一入口，
# 否则等于给 H5 开了一条绕过闸门的后门。:80 现为纯 301 跳 HTTPS 的重定向服务器。
# proxy_ssl_verify 默认 off：证书由浏览器侧校验，此处是本机回环，闸门不变。
# ---------------------------------------------------------------------------
proxy_pass https://127.0.0.1:443;
proxy_http_version 1.1;
proxy_ssl_server_name on;
proxy_ssl_name v2-api.feige-campus.com;
proxy_set_header Host v2-api.feige-campus.com;
proxy_set_header X-Real-IP $remote_addr;
# 覆写而不是追加：H5 客户端自带的 X-Forwarded-For 不可信，只传 real_ip 还原后的 $remote_addr。
proxy_set_header X-Forwarded-For $remote_addr;
proxy_set_header X-Forwarded-Proto https;
# 注意：proxy_read_timeout 不放进公共 include —— 各 location 必须自己设。
# 否则媒体正则 location 先设 600s 再 include 本文件，会与这里的 75s 在同一上下文重复，
# nginx -t 直接报 "directive is duplicate" 起不来。
