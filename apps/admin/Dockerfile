# ===== Build Stage (Vue3 + Vite) =====
FROM node:22-alpine AS builder
RUN corepack enable && corepack prepare pnpm@10.0.0 --activate
WORKDIR /build
COPY package.json pnpm-lock.yaml ./
# D9修复: 项目使用pnpm而非npm
RUN pnpm install --frozen-lockfile --registry https://registry.npmmirror.com
COPY . .
RUN pnpm run build

# ===== Runtime Stage =====
# D8修复: nginx 1.27-alpine → 1.28-alpine (安全补丁)
FROM nginx:1.28-alpine
LABEL maintainer="feige-campus"
COPY --from=builder /build/dist /usr/share/nginx/html
# I1修复: 创建 docker/nginx.conf 文件确保路径正确
COPY docker/nginx.conf /etc/nginx/conf.d/default.conf
EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]
