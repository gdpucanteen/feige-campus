# V2 反向代理公共头（被 nginx.conf 各 location include）
# proxy_pass 带变量 => 每次请求经 resolver 解析，副本增减（scale / rollout）无需 reload
proxy_http_version 1.1;
proxy_set_header Host $host;
proxy_set_header X-Real-IP $remote_addr;
# 覆写而不是追加：$proxy_add_x_forwarded_for 会把客户端自带的假 X-Forwarded-For 留在最左，
# 后端一旦按最左值采信就能伪造来源 IP。$remote_addr 已由 real_ip 模块还原为真实客户端，只传它。
proxy_set_header X-Forwarded-For $remote_addr;
proxy_set_header X-Forwarded-Proto $scheme;
proxy_set_header X-Request-Id $request_id;
proxy_pass http://$v2_upstream$request_uri;
