# Feige Campus V2 PM 审查整改最终证据报告

生成时间：2026-09-27（Asia/Shanghai）  
审计基线：`c861bf337ee49808b359355dfd02ad9d56b1f74b`  
分支：`codex/v2-readiness-20260925`  
证据目录：`audit-evidence/closure/2026-09-27T102638429Z`

## 最终结论

**NO-GO。禁止直接上线。**

本轮已完成大量代码整改和本地可验证门禁，但没有形成生产放行所需的真实基础设施、第三方服务和灾备证据。Closure gate 的当前结果为：

```json
{
  "status": "FAIL",
  "classification": "FAILED",
  "verified": false,
  "production_proof": false,
  "failures": ["strict-config"],
  "blockers": [
    "alert-delivery",
    "payment-sandbox",
    "recovery-drill",
    "product-acceptance"
  ]
}
```

原始结果见 [closure-summary.json](./closure-summary.json)。

## 已完成且有证据的整改

- V2-only 运行面清理：`node scripts/v2/assert-v2-only.mjs` 通过，运行性 `/v1/` 命中为 0。
- 小程序和管理后台旧 AI 入口、旧分包/菜单/路由、共享客户端和构建入口清理。
- Admin AI V2 会话、SSE 事件、断线恢复、幂等键、取消/超时/权限/限流/服务端错误态的代码与测试基础已补齐。
- 学生认证和材料读取统一学校授权范围，补充跨校拒绝路径。
- 搜索 ES-off 降级守卫、Inbox 真实事件元数据、生产能力守卫、管理导出取件接口已补齐。
- Admin users keyword、本地下线按钮、国际化硬编码提示和能力表相关前端问题已整改。
- OpenAPI、生成类型、契约测试、V29–V35 Flyway migration/rollback 已同步。
- 支付/恢复/告警/产品验收 harness 和 closure gate 已建立，外部依赖不可用时会明确报告 `BLOCKED_EXTERNAL`，不会伪造通过。

## 已通过的本地门禁

以下日志均位于 `audit-evidence/`：

| 门禁 | 结果 | 证据 |
|---|---|---|
| V2-only 扫描 | PASS，运行性 `/v1/` = 0 | `final-assert-v2-only-2026-09-27.log` |
| Contract sync | PASS，115 operations / 90 paths | `final-contract-sync-2026-09-27.log` |
| Schema catalog | PASS，35 migrations / 89 tables / orphan 0 | `final-schema-catalog-2026-09-27.log` |
| Migration 连续性 | PASS，V1–V35，rollback 35 | `final-migrations-2026-09-27.log` |
| Baseline / ledger | PASS | `final-baseline-2026-09-27.log`、`final-ledger-2026-09-27.log` |
| Metric emission / contract | PASS | `final-metric-emission-2026-09-27.log`、`final-metrics-contract-2026-09-27.log` |
| Runtime gate | PASS，12 gates，problems=[] | `final-gate-runtime-2026-09-27.log` |
| Frontend bug scan | PASS，0 errors / 0 warnings，硬编码中文提示 0 | `final-frontend-bugs-2026-09-27.log` |
| Admin 包级验证 | PASS，31 files / 422 tests；type-check/build 通过 | 相关包输出与测试报告 |
| Mini-program 包级验证 | PASS，18 files / 98 tests；type-check 与独立 Taro build 通过 | 相关包输出与测试报告 |
| API contract/core | PASS，契约 39 tests；core 31 tests | 相关包输出与测试报告 |
| Backend unit test | PASS，12 Maven modules，failures=0，errors=0，skipped=0 | Maven Surefire 输出 |
| SpotBugs/CI profile | PASS，BugInstance=0，Error=0 | Maven `-Pci verify` 输出 |

## 当前阻断项

### 1. 根级 Turbo 门禁仍失败

命令：

```text
pnpm type-check
pnpm test
pnpm build
```

三者均在 `@feige/i18n:build` 报 `TS5033: Could not write file ... UNKNOWN`。单独执行 `pnpm --filter @feige/i18n build` 和 `verify-all` 可以通过，因此当前证据显示为 Windows/Turbo 子进程写入异常，不能把根级失败改写为通过，也不能通过删除 dist 或改变门禁依赖关系规避。

证据：

- `root-type-check-2026-09-27-serial.log`
- `root-type-check-2026-09-27-no-daemon.log`
- `root-test-2026-09-27.log`
- `root-build-2026-09-27.log`
- `i18n-build-2026-09-27.log`

### 2. Docker-backed 集成和真实环境未验证

`mvn -B -ntp -Pintegration test` 的结果为 `100 tests, 0 failures, 38 errors, 62 skipped`，错误主要来自 Testcontainers 无法连接 Docker daemon；不能用单元测试替代集成证据。

`docker info` 失败：Docker Desktop Linux engine named pipe 不可用。

因此以下保持 `UNVERIFIED`/`BLOCKED_EXTERNAL`：MySQL、Redis、RabbitMQ、Elasticsearch、对象存储、病毒扫描、AI provider sandbox/流式断线/扣费、真实支付回调/退款/提现/对账/死信、通知/WebSocket/SSE、K8s staging、备份恢复、Prometheus/Grafana/Alertmanager 告警送达与恢复、微信开发者工具真实构建。

### 3. Closure strict-config 失败

以下生产配置仍缺失或为占位，不能提交真实值到仓库，必须由部署环境注入并在 staging/production 重新验收：

`CHAT_API_V3_KEY`、`WECHAT_MCH_SERIAL_NO`、`TIANQUE_MERCHANT_KEY`、`PAYMENT_CALLBACK_URL`、`PAYMENT_CALLBACK_REFUND_URL`、`PAYMENT_CALLBACK_TRANSFER_URL`、`PAYMENT_CALLBACK_IP_WHITELIST`、`TRUSTED_PROXY_PREFIXES`、`GRAFANA_ADMIN_PASSWORD`、`OBJECT_STORAGE_URI`、`OBJECT_STORAGE_ACCESS_KEY`、`OBJECT_STORAGE_SECRET_KEY`。

其中生产可信代理范围、支付回调 CIDR、Kubernetes 非敏感占位符是明确失败项。

## 重新申请 GO 前必须补齐

1. 在可用的 Docker/staging 集群重新执行 Maven integration、告警送达、恢复演练和产品验收。
2. 提供支付 sandbox 地址和真实验签/重复回调/退款/提现/对账/死信证据。
3. 提供 `V2_BASE_URL`，执行真实 API/前端产品验收。
4. 由部署系统注入上述生产配置，完成可信代理和支付回调 CIDR 的审查；不得把密钥写入仓库。
5. 解决根级 Turbo + i18n 的 Windows 写入异常，并重新通过 `pnpm type-check/test/build`。
6. 重新生成带时间戳、commit SHA、命令、退出码和日志路径的完整 closure evidence。
7. 检查工作树，移除构建产物、缓存、真实密钥和生产数据后，才可进入发布审批。

在上述证据全部补齐前，不得宣称“所有功能正常”“零 Bug”“行业顶级”或“具备生产上线条件”。

