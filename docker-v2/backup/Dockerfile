# ============================
# 肥哥校园 V2 备份镜像：mysql:8.4 + rclone
# 构建上下文 = 本目录（docker-compose.yml 中 context: ./backup）
#   docker build -f docker-v2/backup/Dockerfile -t feige-v2-backup:8.4-rclone docker-v2/backup
#
# 为什么不是裸 mysql:8.4：官方镜像内没有任何跨故障域上传工具（rclone/aws/gsutil 全缺，
# 审计 P0-4 实测），backup-v2.sh 的上传分支因此永不生效、恒以 exit 3 结束——
# "备份已上传到跨故障域存储"这一 RPO 前提在裸镜像上按设计不成立。
# 本镜像补 rclone 官方静态二进制；mysqldump 等工具沿用基座。
# 凭据仍经环境变量注入（OBJECT_STORAGE_URI / ACCESS_KEY / SECRET_KEY），不进镜像层。
#
# ⚠️ 构建需可达 yum.oracle.com 与 downloads.rclone.org。离线环境两种兜底：
#   a) 事前下载 rclone linux-amd64 静态二进制放进本目录，启用下方 COPY 分支并注释 RUN 块；
#   b) 在有网的部署/构建机上构建后 docker save | docker load 搬运。
# ============================

FROM mysql:8.4

# ⚠️ 构建参数不能叫 RCLONE_VERSION：Docker 的 ARG 会作为环境变量传给 RUN，
# 而 rclone 会把任何 RCLONE_* 环境变量映射成命令行 flag（RCLONE_VERSION → --version），
# 于是 `rclone version` 启动即 CRITICAL: invalid argument "current" for "--version"。
# 2026-10-20 实测踩过；改名为不冲突的 RCLONE_ZIP_VERSION，并在调用前 unset 掉。
ARG RCLONE_ZIP_VERSION=current

# Oracle Linux 基座：microdnf 装 curl/unzip，再取 rclone 官方静态二进制
RUN set -eux; \
    microdnf install -y curl unzip ca-certificates; \
    microdnf clean all; \
    arch="$(uname -m)"; \
    case "$arch" in \
        x86_64)  rc="linux-amd64" ;; \
        aarch64) rc="linux-arm64" ;; \
        *) echo "unsupported arch: $arch" >&2; exit 1 ;; \
    esac; \
    curl -fsSLO "https://downloads.rclone.org/rclone-${RCLONE_ZIP_VERSION}-${rc}.zip"; \
    # 注意：`rclone-current-linux-amd64.zip` 里的目录名带具体版本号（rclone-v1.xx.x-linux-amd64/），
    # 不是 `rclone-current-.../`；用通配目录名取二进制，避免"current 一升级构建就断"。
    # 2026-10-20 实测：写死目录名时 unzip 报 "filename not matched" → exit 11，镜像构建失败。
    unzip -j "rclone-${RCLONE_ZIP_VERSION}-${rc}.zip" "*/rclone" -d /usr/local/bin/; \
    rm -f "rclone-${RCLONE_ZIP_VERSION}-${rc}.zip"; \
    unset RCLONE_ZIP_VERSION; \
    /usr/local/bin/rclone version

# 离线兜底（启用前注释上方 RUN 块）：
# COPY rclone-linux-amd64 /usr/local/bin/rclone
# RUN chmod +x /usr/local/bin/rclone && /usr/local/bin/rclone version

# 备份脚本与循环由 compose 挂载（./backup-loop.sh + scripts/v2/backup-v2.sh），不 COPY 进层，
# 与既有挂载布局保持一致：改脚本不用重建镜像。
