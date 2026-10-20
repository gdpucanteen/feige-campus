# 2026-10-20 R-07 / R-03 / R-18 证据归档

任务：Team task-12（R-07 清理 k8s overlay TRUSTED_PROXY_PREFIXES 幽灵注入；R-03 登记数据层生产 HA
现状与验收判据；R-18 监控校验镜像版本漂移核对）。
执行者：data-config-audit-2。执行环境：本机 Windows + Docker Desktop（daemon 29.8.0 可用）、
kubectl 客户端（无集群连接）。**本目录不是 staging/production 运行时证据**：没有连接任何集群、
没有 `kubectl apply`，只做离线渲染与清单层门禁。

## 1. 改动文件（本任务 scope 内）

| 文件 | 改动 |
|---|---|
| `k8s-v2/overlays/production/backend-config-patch.yaml` | 删除 `TRUSTED_PROXY_PREFIXES: "REPLACE_ME_INGRESS_SERVICE_CIDR"`（原 R-07 点名的幽灵注入），替换为 XFF 信任链说明（native + internal-proxies；不读该键） |
| `k8s-v2/overlays/staging/backend-config-patch.yaml` | 删除 `TRUSTED_PROXY_PREFIXES: "10.244.0.0/16"`，替换为同一说明（含 `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES` 覆写方式） |
| `k8s-v2/base/backend-configmap.yaml` | 注释补充"overlay 残留注入已删（R-07），从 base 到 overlay 都不存在该键" |
| `k8s-v2/base/ingress.yaml` | 重写真实客户端 IP 注释：删掉"与 TRUSTED_PROXY_PREFIXES 对账/verify-deploy 负责核对该项"的错误说法，改为 ingress-nginx 全局行为 + backend RemoteIpValve + internal-proxies 两端判据 |
| `k8s-v2/README.md` | §5 增加 RPO-RTO §3.1 指针（R-03）与 XFF 信任链说明 |
| `docs/architecture-v2/RPO-RTO.md` | 新增 §3.1「数据层生产 HA：现状与待决事项（R-03，P0 —— 只能登记，不可伪造证据）」：现状/HA-1~HA-5 待决表（MySQL/Redis/RabbitMQ/ES/应用侧）/验收命令/owner/前置依赖 |
| `docs/architecture-v2/CONFIGURATION.md` | §1 注入原则与 §3.8/§4 差异表同步"overlay 注入已清理（R-07）"口径 |
| `docs/architecture-v2/MONITORING-VERSION-ALIGNMENT.md` | 新增（R-18）：版本对照、漂移风险、对齐建议 A/B/C、运行版本实测、未实测部分登记、owner/前置依赖 |

未改动（另一 AI 正在改，按任务要求只核对不落盘）：`.github/workflows/ci-v2.yml`、`docker-v2/docker-compose.yml`。

## 2. R-07 验证（本目录内原始输出）

```bash
kubectl kustomize k8s-v2/overlays/staging  > kustomize-staging.yaml   # EXIT=0, 533 行
kubectl kustomize k8s-v2/overlays/production > kustomize-production.yaml # EXIT=0, 540 行
# 渲染产物里 TRUSTED_PROXY / REPLACE_ME_INGRESS 命中数：0（staging + production 两文件）
```

`scripts/v2/verify-deploy.ps1`（Docker daemon 可用，compose 走真实渲染）：

```bash
powershell -File scripts/v2/verify-deploy.ps1 -Environment staging   # PASS 61 / INFO 1 / FAIL 0，exit 0
#   含 [PASS] docker compose config -q
#   含 [PASS] k8s 非敏感占位待替换 :: 无未替换占位
#   含 [PASS] nginx 写入口停写判据覆盖 :: 11 个反代 location：10 个 include 闸门、1 个显式豁免（callbacks）
powershell -File scripts/v2/verify-deploy.ps1 -Environment production # PASS 61 / FAIL 1 / INFO 2，exit 1
#   唯一 FAIL = 生产环境变量未在本 shell 注入（KMS 环境变量，属本机环境缺失，不是清单缺陷）；
#   原 R-07 导致的 “k8s 非敏感占位待替换 :: 1 处 REPLACE_ME” FAIL 已消失（对比 10-18 记录为 2 FAIL）
```

日志：`verify-deploy-staging.log`、`verify-deploy-production.log`、`kustomize-staging.err`、`kustomize-production.err`。

## 3. R-03 登记（不是证据）

见 `docs/architecture-v2/RPO-RTO.md` §3.1。要点：k8s-v2 不含数据层对象；docker-v2 全单副本；
MySQL/Redis/RabbitMQ/ES 的 RPO/RTO 在中间件层**不成立**；列出 HA-1~HA-5 的验收命令与 owner，
并要求原始输出进入 `audit-evidence/` 后才可声称达成。本目录**不包含**任何中间件拓扑/故障切换证据。

## 4. R-18 核对（只出清单与建议，不改 CI/compose）

快照（2026-10-20T07:00+08:00，两文件正被另一 AI 编辑，行号以内容为准）：

| 用途 | CI 镜像 | 运行镜像 | 差异 |
|---|---|---|---|
| promtool 校验 | `prom/prometheus:v2.54.0` ×4 处 | `prom/prometheus:v3.13.0` | 跨 major（2.x↔3.x） |
| amtool 校验 | `prom/alertmanager:v0.27.0` | `prom/alertmanager:v0.34.1` | 7 个 minor |

用**运行版本镜像**实测现有全部校验对象 → 全部 SUCCESS/exit 0（`r18-promtool-runtime.log`、
`r18-amtool-promtool-config.log`）：3 条 promtool 判据 + k8s 4 条 V2Gate 规则 + amtool check-config。
旧版本镜像未能复跑：本机无法访问 `registry-1.docker.io`（Docker Desktop 无 HTTPS 代理，
`prom/prometheus:v2.54.0`、`prom/alertmanager:v0.27.0` pull 均超时失败，见 `r18-old-version-pull.log`）。
建议：把 CI 校验镜像对齐到运行版本（v3.13.0 / v0.34.1），并新增版本一致性门禁脚本；
详见 `docs/architecture-v2/MONITORING-VERSION-ALIGNMENT.md`。

## 5. 复跑方式

```bash
cd <repo>
kubectl kustomize k8s-v2/overlays/staging
kubectl kustomize k8s-v2/overlays/production
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/v2/verify-deploy.ps1 -Environment staging
# R-18 复跑（需要能拉到对应镜像的环境）：
docker run --rm -v "$PWD/docker-v2/monitoring:/m:ro" --entrypoint promtool prom/prometheus:v3.13.0 check rules /m/rules/v2-alerts.yml
docker run --rm -v "$PWD/docker-v2/monitoring:/m:ro" --entrypoint amtool prom/alertmanager:v0.34.1 check-config /m/alertmanager.yml
```
