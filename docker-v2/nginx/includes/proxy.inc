# V2 反向代理公共头（被 nginx.conf 各 location include）
# proxy_pass 带变量 => 每次请求经 resolver 解析，副本增减（scale / rollout）无需 reload
proxy_http_version 1.1;
proxy_set_header Host $host;
proxy_set_header X-Real-IP $remote_addr;
proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
proxy_set_header X-Forwarded-Proto $scheme;
proxy_set_header X-Request-Id $request_id;
proxy_pass http://$v2_upstream$request_uri;
