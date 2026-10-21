# R-13 收尾：k8s 支付回调 Ingress 源 IP 白名单接线（2026-10-22）

## 背景

R-13 审计剩余项：k8s 侧没有 ingress-nginx 源 IP 白名单注解，回调面只有应用层 fail-closed。
`whitelist-source-range` 是 Ingress 级注解、不能按 path 设置，因此在主 Ingress（承载全部 `/api/v2`）上挂它
会波及普通用户流量。本目录记录**清单侧接线 + 部署判据**，真实 CIDR/集群生效仍属外部执行。

## 改动

| 文件 | 内容 |
|---|---|
| `k8s-v2/overlays/production/callbacks-ingress.yaml` | 新增独立 Ingress `feige-v2-callbacks`：同 host `v2-api.feige-campus.com`，只承载 `/api/v2/callbacks` Prefix；注解 `nginx.ingress.kubernetes.io/whitelist-source-range: "REPLACE_ME_PAYMENT_CALLBACK_CIDRS"`（与 `PAYMENT_CALLBACK_IPS` 同源，待注入真实 CIDR） |
| `k8s-v2/overlays/production/kustomization.yaml` | resources 增加 `callbacks-ingress.yaml` |
| `scripts/v2/verify-deploy.ps1` | 新增 **R-13b** 判据（production only）：独立 Ingress 存在、名称正确、whitelist 注解存在且非占位、只承载 `/api/v2/callbacks`、不得出现 `/api/v2` 全站路径、渲染产物包含该 Ingress；任一项不满足即 FAIL |
| `docs/operations/V2-EXTERNAL-BLOCKERS.md` §7 | 现状/落点/验收/证据更新：仓库侧已接线，真实 CIDR+集群验证仍待外部 |
| `docs/operations/V2-RELEASE-CHECKLIST.md` §5.1 ② | 三处 CIDR 同源（应用/compose nginx/k8s ingress）+ R-13b 验收 |
| 台账 R-13 / FINAL-REPORT | 同步"清单已接线、真实 CIDR 外部待注入" |

## 验证（本机，2026-10-22 03:5x）

| 检查 | 结果 | 日志 |
|---|---|---|
| `kubectl kustomize k8s-v2/overlays/production` | PASS：渲染出 `name: feige-v2-callbacks`、`whitelist-source-range`、`path: /api/v2/callbacks` | 命令输出（见下） |
| `verify-deploy.ps1 -Environment staging` | **PASS 62 / FAIL 0 / INFO 1**（不变；R-13b 仅 production 执行） | `verify-staging.log` |
| `verify-deploy.ps1 -Environment production`（占位未注入） | **FAIL 3**：其中 **R-13b FAIL**（whitelist 仍为 `REPLACE_ME_PAYMENT_CALLBACK_CIDRS`）+ 2 条既有生产 env 缺失 | `verify-production.log` |
| 正例：临时注入 `203.0.113.0/24,203.0.113.128/25` 后 production verify | **R-13b PASS**（其余生产 env 缺失仍为预期 FAIL） | `verify-production-positive-test.log` |
| 负例：恢复占位后 production verify | **R-13b FAIL**（判据有牙，不会假绿） | `verify-production.log` |

> 正例注入只用于验证判据判别力，已即时恢复占位；仓库内不含真实回调 CIDR。

## 边界（为什么还不能宣称 R-13 全闭环）

1. **真实 CIDR 未注入**：值来自微信支付/天阙官方公告且会更新；未提供前 `verify-deploy -Environment production` 按设计 FAIL。
2. **真集群未验证**：ingress-nginx 对同 host 多 Ingress 的 location 合并、whitelist allow/deny 实际生效、
   DNS/TLS、控制器真实客户端 IP（`use-forwarded-headers`/`proxy-real-ip-cidr`）只能在目标集群实测。
3. compose 边缘层 `docker-v2/nginx/includes/callback-ip.inc` 仍是 `deny all` 占位（同样需真实 CIDR）。
4. 应用层 `CallbackIpAllowlistFilter` 已有隔离运行证据（`../20261020-r13-runtime/`），但 staging/集群需重跑。

## 复现命令

```powershell
kubectl kustomize k8s-v2/overlays/production | Select-String 'feige-v2-callbacks|whitelist-source-range|/api/v2/callbacks'
pwsh -File scripts/v2/verify-deploy.ps1 -Environment staging      # 期望 PASS 62
pwsh -File scripts/v2/verify-deploy.ps1 -Environment production   # 真实 CIDR 未注入时期望 FAIL（R-13b）
```

真实执行步骤见 `docs/operations/V2-EXTERNAL-BLOCKERS.md` §7.4（含注入 CIDR、apply/rollout、白名单内外 curl 矩阵）。
