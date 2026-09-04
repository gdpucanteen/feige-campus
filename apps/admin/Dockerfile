# ===== Build Stage (Vue3 + Vite) =====
FROM node:22-alpine AS builder
RUN corepack enable && corepack prepare pnpm@10.0.0 --activate
WORKDIR /build
# 修复: pnpm-lock.yaml 在项目根目录，需要从根目录 COPY
COPY pnpm-lock.yaml package.json pnpm-workspace.yaml ./
COPY apps/admin/package.json apps/admin/
COPY packages/shared-types/package.json packages/shared-types/
COPY packages/i18n/package.json packages/i18n/
COPY packages/ui/package.json packages/ui/
# 安装依赖（从根目录，pnpm workspace 模式）
RUN pnpm install --frozen-lockfile --registry https://registry.npmmirror.com
# 复制源代码
COPY apps/admin/ apps/admin/
COPY packages/ packages/
# 构建 admin
WORKDIR /build/apps/admin
RUN pnpm run build

# ===== Runtime Stage =====
# D8修复: nginx 1.27-alpine → 1.28-alpine (安全补丁)
FROM nginx:1.28-alpine
LABEL maintainer="feige-campus"
# BUG-349修复: 创建非root用户运行nginx
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
COPY --from=builder /build/apps/admin/dist /usr/share/nginx/html
# I1修复: 创建 docker/nginx.conf 文件确保路径正确
COPY apps/admin/docker/nginx.conf /etc/nginx/conf.d/default.conf
# BUG-349修复: 确保非root用户可访问必要的目录
RUN chown -R appuser:appgroup /usr/share/nginx/html /var/cache/nginx /var/run /etc/nginx/conf.d
EXPOSE 80
# BUG-349修复: 使用非root用户运行
USER appuser
# BUG-349修复: 临时目录使用 tmpfs（在 docker-compose.yml 中配置 read_only + tmpfs）
CMD ["nginx", "-g", "daemon off;"]
