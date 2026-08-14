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
| `docker-compose.blue.yml` | Blue 环境覆盖 — 端口 8083/8084，含完整 healthcheck |
| `docker-compose.green.yml` | Green 环境覆盖 — 端口 8085/8086，含完整 healthcheck |
| `docker/nginx/nginx-blue-green.conf` | 蓝绿 Nginx 配置 (含 upstream 切换点) |
| `scripts/blue-green-deploy.sh` | 部署脚本（含健康检查 + 自动回滚） |
| `scripts/blue-green-rollback.sh` | 回滚脚本（含健康检查 + 日志输出） |

## 健康检查机制 (G-2 修复)

### 部署脚本健康检查流程

```
启动目标环境
    ↓
轮询 /actuator/health (最多 30 次 × 5s = 150s)
    ↓
    ├── UP → 继续部署
    │       ↓
    │   切换 Nginx upstream (awk + nginx -t + nginx -s reload)
    │       ↓
    │   切换后验证 (后端健康 + Nginx 代理)
    │       ↓
    │       ├── 验证通过 → 部署成功 ✅
    │       └── 验证失败 → 自动回滚到旧环境 ❌
    │
    └── 非 UP (150s 超时) → 自动回滚
                             ↓
                         停止失败环境
                         恢复 Nginx 配置备份
                         保持旧环境运行
```

### 蓝绿环境 Healthcheck 配置

Blue 和 Green 环境的后端容器均配置完整的 healthcheck：

| 参数 | 值 | 说明 |
|------|-----|------|
| test | `curl -sf http://localhost:{port}/actuator/health` | Spring Boot Actuator 健康端点 |
| interval | 15s | 检查间隔 |
| timeout | 10s | 超时时间 |
| retries | 10 | 最大重试次数 |
| start_period | 60s | 启动宽限期（等待 Spring Boot 初始化） |

### 自动回滚触发条件

1. **健康检查超时**: 目标环境在 150s 内未通过健康检查
2. **Nginx 配置修改失败**: awk 替换后验证未找到目标配置
3. **Nginx 配置测试失败**: `nginx -t` 返回错误
4. **切换后验证失败**: Nginx 切换后后端不可达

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
# 自动检测回滚目标（从 Nginx 配置读取当前活跃环境）
./scripts/blue-green-rollback.sh

# 或指定回滚到哪个环境
./scripts/blue-green-rollback.sh blue
```

## 部署流程详解

1. **拉取最新代码** — `git pull origin main`（非 git 仓库时跳过）
2. **拉取最新镜像** — `docker compose pull`
3. **检查 Nginx 蓝绿配置** — 确保 Nginx 使用 `nginx-blue-green.conf`，验证配置加载成功
4. **启动目标环境** — 启动非活跃环境的 backend 和 admin
5. **健康检查** — 轮询 `/actuator/health`，检查 `status:UP`（最多 30 次 × 5s = 150s）
6. **切换 Nginx** — 通过 `awk` 精确匹配 `upstream backend_active` 块并替换 server 行，`nginx -t` 验证配置，`nginx -s reload` 生效
7. **切换后验证** — 验证后端健康 + Nginx 代理正常，失败自动回滚
8. **保留旧环境** — 10 分钟后自动清理，期间可手动回滚

## 端口分配

| 服务 | Blue | Green |
|------|------|-------|
| Backend | 8083 | 8085 |
| Admin | 8084 | 8086 |

## 注意事项

- 首次切换到蓝绿部署时，需要先停止现有服务
- 部署脚本自动检测当前活跃环境（通过检查 Nginx 配置中的 upstream）
- 部署脚本自动检测项目根目录（优先使用 `/opt/feige-campus`，否则使用脚本所在目录的上一级）
- 旧环境会在 10 分钟后自动清理，如需回滚请在此时间内操作
- 回滚脚本会验证旧环境健康状态后再切换
- 所有操作日志输出到标准输出，可通过 `journalctl` 或日志文件查看
- 健康检查失败时自动输出容器最后 20 行日志，便于排查
