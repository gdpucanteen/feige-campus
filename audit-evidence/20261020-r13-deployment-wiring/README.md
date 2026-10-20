# 2026-10-20 R-13 部署接线（回调 IP 白名单 / admin 白名单强校验）证据归档

任务：Team task-14 — 把安全整改 R-13 的应用层闸（`CallbackIpAllowlistFilter` 回调 IP 白名单
fail-closed、`AdminIpWhitelistStartupCheck` admin 白名单空表拒绝启动）落到 compose / k8s / 发布清单。
执行者：data-config-audit-2。环境：Windows + Docker Desktop（daemon 可用）、kubectl 客户端（**无集群连接**）。

> 本目录是**清单层静态验证**，不是 staging 运行时证据：没有连接集群、没有重启 staging、没有对
> 真实回调做端到端投递。下面"边界"一节逐条登记未验证项。

## 1. 改动文件（本任务 scope）

| 文件 | 改动 |
|---|---|
| `docker-v2/docker-compose.yml` | backend env 增加 `PAYMENT_CALLBACK_IPS: ${PAYMENT_CALLBACK_IPS:-}` 与 `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED: ${FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED:-false}`；注释写明"staging 基线 false；生产必须 true 且先播种 admin_ip_whitelist；回调空 = 全部 403" |
| `docker-v2/.env.example` | 新增两键示例与说明：`PAYMENT_CALLBACK_IPS=`（注释给示例 CIDR、要求与 nginx `callback-ip.inc` 逐条同源）、`FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED=false`（生产 true + 先播种；staging 也跑 prod profile，缺省 false 是必需的显式降档） |
| `k8s-v2/overlays/production/backend-config-patch.yaml` | 显式 `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED: "true"` + 首次部署播种白名单 SQL 示例与顺序说明；`PAYMENT_CALLBACK_IPS: ""`（键必须存在，真实通道 CIDR 由部署侧注入；空 = 403 fail-closed）；同时删除/改写已过时的"回调无 IP 过滤器"注释 |
| `k8s-v2/overlays/staging/backend-config-patch.yaml` | 显式 `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED: "false"`（否则命中 prod 默认 true → 重建 staging 因空表白名单拒绝启动）；`PAYMENT_CALLBACK_IPS: ""` + 注入说明 |
| `scripts/v2/verify-deploy.ps1` | 新增「2.5 R-13 部署接线对账」：compose 源文件必须有两条 env 映射（admin 基线 false）；k8s 渲染后 ConfigMap 必须显式 admin-required（production=true / staging=false）且含 `PAYMENT_CALLBACK_IPS` 键、值不得是未替换占位符；渲染不可用时登记 SKIP。另把 `PAYMENT_CALLBACK_IPS` 加入 prod 必填环境变量集 |
| `docs/operations/V2-RELEASE-CHECKLIST.md` | §5 更新过时的"回调无 IP 白名单"表述；新增 **§5.1「R-13 部署前置」两条**（① admin 白名单播种 + require=true 顺序/SQL/验收；② `PAYMENT_CALLBACK_IPS` 与 `nginx callback-ip.inc` 同源注入 + fail-closed 语义 + 验收） |

未改动：`ci-v2.yml`（任务要求不碰）；application.yml（应用侧代码/配置由 security-audit-2 已完成）。

## 2. 验证命令与结果（原始输出见同目录日志/渲染产物）

```bash
# 1) compose 渲染（--env-file .env.example）
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env.example config
# EXIT=0；backend env 渲染出：
#   FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED: "false"
#   PAYMENT_CALLBACK_IPS: ""
# 渲染全文：compose-config-rendered.yaml
```

```bash
# 2) k8s 两 overlay 渲染
kubectl kustomize k8s-v2/overlays/staging    # EXIT=0
kubectl kustomize k8s-v2/overlays/production # EXIT=0
# rendered ConfigMap：
#   staging:    FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED: "false" / PAYMENT_CALLBACK_IPS: ""
#   production: FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED: "true"  / PAYMENT_CALLBACK_IPS: ""
# 渲染产物：kustomize-staging.yaml / kustomize-production.yaml
```

```bash
# 3) 部署清单门禁
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/v2/verify-deploy.ps1 -Environment staging
# -> PASS 62 / INFO 1 / FAIL 0，exit 0
#    [PASS] R-13 部署接线（白名单/回调） :: compose 两键已映射（admin required 基线 false）；
#           staging overlay 显式 admin-required 且渲染 ConfigMap 含 PAYMENT_CALLBACK_IPS

powershell -NoProfile -ExecutionPolicy Bypass -File scripts/v2/verify-deploy.ps1 -Environment production
# -> PASS 62 / FAIL 1 / INFO 2，exit 1
#    [PASS] R-13 部署接线（白名单/回调） :: ... production overlay 显式 admin-required ...
#    [FAIL] 生产环境变量注入（本 shell 未注入 KMS 环境变量；这是本机环境缺失，不是清单缺陷；
#           PAYMENT_CALLBACK_IPS 已列入该必填集，说明它被当作生产必需项核对）
# 日志：verify-deploy-staging.log / verify-deploy-production.log
```

## 3. 被测键的语义（部署侧必须知道）

- `PAYMENT_CALLBACK_IPS` → `feige.v2.payment.callback-ips`（`CallbackIpAllowlistFilter`，注册在认证过滤器之前）。
  **空 = `/api/v2/callbacks/**` 全部 403**（fail-closed 设计）。必须与
  `docker-v2/nginx/includes/callback-ip.inc` 的 `allow` 清单逐条同源（nginx 是边缘第一层、手写文件；
  应用层是第二层）。k8s 侧 ingress-nginx 源 IP 白名单注解尚未接线，应用层是当前唯一收口。
- `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED` → `feige.v2.admin.require-configured`
  （`AdminIpWhitelistStartupCheck`）。**true = 启动期读 `admin_ip_whitelist`，空表直接拒绝启动**。
  dev/staging 默认 false；prod profile 默认 true。staging 也跑 prod profile，所以 staging overlay
  必须显式 false，否则重建 staging 会因空表拒绝启动（这是本任务要修的核心缺口）。

## 4. 边界（未验证项，不得当作已达成）

1. **未重启 staging**：Docker daemon 可用，但本任务只做 `docker compose config` 静态渲染；没有
   `up -d` 重建，因此"admin 白名单空表拒绝启动"的运行时行为、以及"播种后可正常启动"未实测。
2. **未连 k8s 集群**：只 `kubectl kustomize` 离线渲染；未 apply、未验证 ConfigMap 热更新/Pod 滚动。
3. **未做真实回调端到端**：没有对 `/api/v2/callbacks/**` 投递真实/沙箱回调，403→放行链路未实测。
4. `docker-v2/nginx/includes/callback-ip.inc` 仍是 `deny all` 占位（示例 allow 行被注释）；
   **部署时必须填入与 `PAYMENT_CALLBACK_IPS` 同源的 CIDR**，否则边缘层会把所有回调拒掉。
5. `verify-deploy.ps1` 是 UTF-8 **带 BOM** 的脚本（Windows PowerShell 5.1 解析中文必需）；
   后续编辑必须保留 BOM，否则脚本在 5.1 下语法错（本任务编辑后已恢复 BOM 并 parse-check=0）。

## 5. 复跑方式

```bash
cd <repo>
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env.example config
kubectl kustomize k8s-v2/overlays/staging
kubectl kustomize k8s-v2/overlays/production
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/v2/verify-deploy.ps1 -Environment staging
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/v2/verify-deploy.ps1 -Environment production
```
