# 蓝绿部署运维指南

## 架构概述

```
                    ┌─────────────┐
                    │   Nginx     │
                    │ (蓝绿配置)   │
                    └──────┬──────┘
                           │
              ┌────────────┴────────────┐
              │                         │
     ┌────────▼────────┐      ┌────────▼────────┐
     │  Blue 环境       │      │  Green 环境      │
     │  backend:8083    │      │  backend:8085    │
     │  admin:8084      │      │  admin:8086      │
     └─────────────────┘      └─────────────────┘
```

## 文件清单

| 文件 | 说明 |
|------|------|
| `docker-compose.blue-green-base.yml` | 蓝绿基础覆盖 — 切换 Nginx 为蓝绿配置 |
| `docker-compose.blue.yml` | Blue 环境覆盖 — 端口 8083/8084 |
| `docker-compose.green.yml` | Green 环境覆盖 — 端口 8085/8086 |
| `docker/nginx/nginx-blue-green.conf` | 蓝绿 Nginx 配置 (含 upstream 切换点) |
| `scripts/blue-green-deploy.sh` | 部署脚本 |
| `scripts/blue-green-rollback.sh` | 回滚脚本 |

## 首次切换到蓝绿部署

```bash
# 1. 停止当前服务
docker compose down

# 2. 使用蓝绿配置启动 (默认指向 Blue)
docker compose -f docker-compose.yml \
  -f docker-compose.blue-green-base.yml \
  -f docker-compose.blue.yml \
  up -d
```

## 日常部署

### 自动部署 (通过 GitHub Actions)
在 GitHub Actions 页面手动触发 CD 工作流，选择 `production` 环境。

### 手动部署
```bash
# 自动检测当前活跃环境，部署到非活跃环境
./scripts/blue-green-deploy.sh

# 或指定目标环境
./scripts/blue-green-deploy.sh green
```

## 回滚

```bash
# 自动检测回滚目标
./scripts/blue-green-rollback.sh

# 或指定回滚到哪个环境
./scripts/blue-green-rollback.sh blue
```

## 部署流程详解

1. **拉取最新代码** — `git pull origin main`
2. **拉取最新镜像** — `docker compose pull`
3. **检查 Nginx 蓝绿配置** — 确保 Nginx 使用 `nginx-blue-green.conf`
4. **启动目标环境** — 启动非活跃环境的 backend 和 admin
5. **健康检查** — 轮询 `/actuator/health` (最多 30 次, 每次 5 秒)
6. **切换 Nginx** — 通过 `sed` 修改 upstream 并 `nginx -s reload`
7. **保留旧环境** — 10 分钟后自动清理, 期间可手动回滚

## 端口分配

| 服务 | Blue | Green |
|------|------|-------|
| Backend | 8083 | 8085 |
| Admin | 8084 | 8086 |

## 注意事项

- 首次切换到蓝绿部署时, 需要先停止现有服务
- 部署脚本会自动检测当前活跃环境 (通过检查 Nginx 配置)
- 旧环境会在 10 分钟后自动清理, 如需回滚请在此时间内操作
- 回滚脚本会验证旧环境健康状态后再切换
- 所有操作日志输出到标准输出, 可通过 `journalctl` 或日志文件查看
