# V2 边缘镜像：官方 nginx 1.28 + brotli 动态模块。
#
# 为什么必须自带模块：Alpine 官方 nginx 不带 br，gzip 只能把 H5 首屏压到 ~482KB；
# 1.6Mbps 冷启动下这是 2.5s 预算的主要缺口。br 同口径 ~392KB。
# 模块从 nginx.org 的 1.28.3 源码 + 系统 libbrotli 编译，vendor 的只有 ngx_brotli 的
# 两个 C 源和 config（见 ./brotli/LICENSE），不依赖 GitHub submodule。
#
# 构建：docker compose -f docker-v2/docker-compose.yml build nginx
FROM nginx:1.28-alpine

COPY brotli /src/brotli

RUN apk add --no-cache brotli-libs

RUN set -eux; \
    apk add --no-cache --virtual .brotli-build build-base linux-headers curl pcre-dev zlib-dev brotli-dev; \
    cd /tmp; \
    curl -fsSLo nginx.tar.gz https://nginx.org/download/nginx-1.28.3.tar.gz; \
    tar xzf nginx.tar.gz; \
    cd nginx-1.28.3; \
    ./configure --with-compat --add-dynamic-module=/src/brotli >/tmp/nginx-configure.log 2>&1; \
    make modules >/tmp/nginx-make.log 2>&1; \
    cp objs/ngx_http_brotli_filter_module.so objs/ngx_http_brotli_static_module.so /usr/lib/nginx/modules/; \
    cd /tmp; \
    rm -rf nginx-1.28.3 nginx.tar.gz /src; \
    apk del .brotli-build
