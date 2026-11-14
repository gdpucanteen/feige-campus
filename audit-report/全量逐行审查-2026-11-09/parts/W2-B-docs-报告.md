# W2-B 类文档逐行审查报告（上线判据文档）

- 审查人：W2-B@wave1
- 审查日期：2026-11-09
- 范围：`docs/operations/V2-*.md` 全部 14 份，逐行读完到末行
- 方法：每份文档逐行读完；提取所有判据（发布门禁、停写闸门、审批证据、恢复演练、告警阈值、性能指标、证据有效期）；逐条交叉核对 `scripts/v2/`、`docker-v2/.env.example`、`.github/workflows/`、`docker-v2/monitoring/rules/v2-alerts.yml`、`server-v2/` 源码。

---

## 总览

| # | 文档 | 行数 | 判据数 | ✅有实现 | ❌不一致/无实现 | ❓外部/人工 |
|---|---|---:|---:|---:|---:|---:|
| 1 | V2-RELEASE-CHECKLIST.md | 382 | 19 | 16 | 2 | 1（签核） |
| 2 | V2-OPERATIONS.md | 529 | 6 | 5 | 1 | 0 |
| 3 | V2-RECOVERY-DRILL.md | 291 | 5 | 3 | 1 | 1（真桶） |
| 4 | V2-EVIDENCE-POLICY.md | 31 | 3 | 1 | 1 | 1（人工归档） |
| 5 | V2-PAYMENT-GO-LIVE.md | 47 | 4 | 2 | 0 | 2（真凭据） |
| 6 | V2-PAYOUT-INTEGRATION.md | 47 | 2 | 2 | 0 | 0 |
| 7 | V2-PERF-MEASURE-GUIDE.md | 190 | 2 | 2 | 0 | 0 |
| 8 | V2-EXTERNAL-BLOCKERS.md | 865 | 7 | 0 | 0 | 7（全部外部） |
| 9 | V2-LAUNCH-GUIDE.md | 193 | 2 | 1 | 1 | 0 |
| 10 | V2-PRELAUNCH-INSPECTION-PLAN.md | 418 | 5 | 3 | 1 | 1（真机） |
| 11 | V2-LOWCODE-PUBLISH-SYNC.md | 76 | 0 | 0 | 0 | 0（runbook） |
| 12 | V2-LOWCODE-REBUILD-PLAN.md | 187 | 0 | 0 | 0 | 0（历史计划） |
| 13 | V2-RELEASE-SMOKE-V77-V80.md | 74 | 0 | 0 | 0 | 0（历史冒烟） |
| 14 | V2-SCHEMA-ORPHAN-CLEANUP-2026-09-22.md | 68 | 0 | 0 | 0 | 0（历史清理） |
| **合计** | **14 份** | **3398** | **55** | **35** | **7** | **13** |

---

## 1. V2-RELEASE-CHECKLIST.md（382 行，发布判据本体）

### 判据清单表

| 判据原文（节） | 判定 | 证据 file:line |
|---|---|---|
| §0.1 SKIP 不算通过；`--max-skipped=0` | ✅ | `scripts/v2/assert-surefire-ran.mjs`（存在，两泳道） |
| §0.2 备份必须非空+sha256+manifest | ✅ | `scripts/v2/backup-v2.sh` 四条硬判据（exit 0/3/4） |
| §1 `mvn -o clean test` 1653/0/0/0 | ✅（数字为快照） | 由 `assert-surefire-ran.mjs` 拦；模块计数会漂移，脚本不硬编码 |
| §1 spotbugs 0 条（已知 feige-platform 2 条 EI_EXPOSE_REP） | ✅（文档如实登记缺口） | `mvn -o -Pci verify` 红在 feige-platform；文档 §1 行 43 明写 |
| §1 `run-e2e-suite.mjs` W8_OWNED 清单 | ✅ | `scripts/v2/run-e2e-suite.mjs` 存在 |
| §2 门禁电池 11 条脚本 | ✅ | `assert-v2-only/check-schema-catalog/check-contract-sync/check-sql-shape/check-v2-migrations/check-baseline-table/assert-surefire-ran/check-ledger-intact/check-metric-emission/check-metrics-contract/check-gate-runtime.mjs` 全部存在 |
| §3.1 backup-v2.sh 四条硬判据 | ✅ | `scripts/v2/backup-v2.sh` |
| §3.3 `recovery-drill.mjs` 全断言 PASS | ✅ | `scripts/v2/recovery-drill.mjs` |
| §3.3 `restore-drill.ps1 -SelfTest` | ❌ | 文档行 201 写 `node scripts/v2/restore-drill.ps1 -SelfTest`，但 restore-drill.ps1 是 PowerShell 脚本，必须用 `pwsh` 调用；`node` 无法执行 .ps1 |
| §4 `verify-deploy.ps1` staging/production | ✅ | `scripts/v2/verify-deploy.ps1` |
| §5.1 `PAYMENT_CALLBACK_IPS` + admin-required | ✅ | `docker-v2/.env.example` 含 `PAYMENT_CALLBACK_IPS`；`CallbackIpAllowlistFilter` fail-closed |
| §5.1 R-13b callbacks-ingress.yaml whitelist 无占位 | ✅ | `k8s-v2/overlays/production/callbacks-ingress.yaml` 存在；`verify-deploy.ps1` R-13b 正负例 |
| §6 开关 EVENTS_TRANSPORT/WECHAT_SUBSCRIBE_ENABLED/OSS_ENABLED/RABBIT_CONCURRENCY | ❌ | `application.yml:93` 有 `RABBIT_CONCURRENCY`，但 `docker-v2/.env.example` 未列 `RABBIT_CONCURRENCY`/`RABBIT_MAX_CONCURRENCY`；运维照文档配 env 时会漏 |
| §7 X-Client-Version / 426 客户端网关 | ✅ | `GatewayGateAndTraceFilter` 相关测试存在 |
| §8 v2-alerts.yml 6 条告警 | ✅ | `V2LedgerImbalance/V2OutboxOldestAgeExceedsRPO/V2DeadLetterOpen/V2PaymentCallbackSignatureFailure/V2TenantMismatchRate/V2DlqNotEmpty` 全部在 `docker-v2/monitoring/rules/v2-alerts.yml` |
| §9 性能基线不劣化 | ✅ | `docs/architecture-v2/PERFORMANCE-BASELINE.md` + `server-v2/.../V2PerformanceBaselineIT.java` |
| §10 五角色签核 | ❓ | 人工，无代码；文档 §10 表格全空白 |
| §11 `run-closure-gates.mjs --json` | ✅ | `scripts/v2/run-closure-gates.mjs` 实际跑 7 个 gate（strict-config/contract-sync/metric-emission/alert-delivery/payment-sandbox/recovery-drill/product-acceptance） |
| §12 `blue-green-deploy.ps1` 8 步切换 | ✅ | `scripts/v2/blue-green-deploy.ps1` 存在；停写→迁移→只读→开写→观察→证据落盘；`docker-v2/nginx/gate/write-enabled` 存在 |

### 文档与实现的不一致清单

- ❌ **F-W2-B-01（P3）**：行 201 `node scripts/v2/restore-drill.ps1 -SelfTest` 解释器错误。.ps1 必须用 `pwsh` 调用，`node` 会直接报语法错。执行人照抄会卡住。
- ❌ **F-W2-B-02（P3）**：§3.3 称 "check-v2-migrations 95/95"，但实际 Flyway 迁移文件已 166 个、最新 V99。脚本 `check-v2-migrations.mjs` 是动态计数不硬编码 95，但文档打印的数字是快照，会误导。

---

## 2. V2-OPERATIONS.md（529 行，运行手册）

### 判据清单表

| 判据原文（节） | 判定 | 证据 |
|---|---|---|
| §1.3 `check-monitoring-version-alignment.mjs` | ✅ | `scripts/v2/check-monitoring-version-alignment.mjs` 存在 |
| §1.5 多副本必须显式注入 `V2_OUTBOX_WORKER_ID`/`V2_JOB_WORKER_ID` | ❌ | `application.yml:259,268` 有占位，但 `docker-v2/.env.example` 未列这两个变量；单副本 compose 跑没问题，多副本部署时运维照 .env.example 配会漏 |
| §2.6 死信处理（dead_letter_event 表 + DeadLetterEntry#abandon） | ✅ | `feige_v2_dlq_open_count` gauge；`DeadLetterEntry#abandon` 代码存在 |
| §3.4 `run-e2e-suite.mjs` | ✅ | 存在 |
| §3.5 `i18n-check.cjs` | ✅ | `scripts/v2/i18n-check.cjs` 存在 |
| §1.4 RabbitMQ quorum 队列 | ✅ | `docker-v2/rabbitmq/rabbitmq.conf`；文档描述单节点 quorum "多数派=1 无容错"为已知缺口 |

### 不一致清单

- ❌ **F-W2-B-03（P3）**：§1.5 要求多副本显式注入 `V2_OUTBOX_WORKER_ID`/`V2_JOB_WORKER_ID`，但 `.env.example` 未登记这两个变量，配置模板与文档要求不一致。

---

## 3. V2-RECOVERY-DRILL.md（291 行，恢复演练手册）

### 判据清单表

| 判据原文（节） | 判定 | 证据 |
|---|---|---|
| §2.2 每月一次恢复演练 | ✅ | `V2RestoreDrillOverdue` expr `time()-max(v2_restore_drill_last_success_timestamp_seconds) > 3888000`（45 天），与文档">45 天"一致 |
| §2.2 `V2BackupStale（>900s）` | ❌ | 实际告警表达式是 `time() - max(v2_backup_last_success_timestamp_seconds) > 1800`（30 分钟=2×备份周期），`v2-alerts.yml:280`；yml 注释明写"阈值=2×900"。文档写 900s 与实际阈值差 1 倍，值班同学按 900s 理解会误判 |
| §2.2 `V2BackupAgeMetricMissing` | ✅ | `v2-alerts.yml:268` `absent(v2_backup_last_success_timestamp_seconds)` |
| §3 backup-v2.sh exit 0 + upload_state=ok | ✅ | `scripts/v2/backup-v2.sh`；local backend 已实测 148/148 表 |
| §4 restore-drill.ps1 从真桶恢复 | ❓ | 真实 S3/OSS 桶未接，local backend 不能证明跨域；属 R-04 外部阻断 |

### 不一致清单

- ❌ **F-W2-B-04（P2）**：§2.2 写 `V2BackupStale（>900s）`，实际阈值 1800s。这是值班 on-call 直接读的数字，写错会导致误报/漏报判断。

---

## 4. V2-EVIDENCE-POLICY.md（31 行，证据规范）

### 判据清单表

| 判据原文 | 判定 | 证据 |
|---|---|---|
| "归档时间超过 7 天的证据不得作为当前发布判据通过" | ❌ | 全仓 `scripts/v2/` 无任何脚本校验证据目录 mtime 或 7 天时效。这是纯人工规则，没有自动化闸门。PM 看文档会以为有自动门禁，实际没有 |
| 证据目录格式（README/commands.log/raw/sha256） | ✅ | 人工约定，无脚本强制；文档写清楚 |
| 证据中不得保留明文密钥/隐私 | ❓ | 人工审查，无扫描脚本 |

### 不一致清单

- ❌ **F-W2-B-05（P2）**：7 天证据时效规则无自动化校验脚本。文档写了一条硬判据，但发布时没有人/没有脚本去验证"这份证据是不是 7 天内的"。建议补 `scripts/v2/check-evidence-freshness.mjs` 或在 closure gate 里加一道。

---

## 5. V2-PAYMENT-GO-LIVE.md（47 行）

| 判据 | 判定 | 证据 |
|---|---|---|
| WECHAT_PAY_* 环境变量配置 | ✅ | `docker-v2/.env.example` 列了 WECHAT_MCH_ID/WECHAT_API_V3_KEY 等 |
| PAYMENT_CALLBACK_URL / REFUND_URL / IPS | ✅ | `.env.example` 有 |
| `payment-sandbox-harness.mjs` PASS_EXTERNAL | ✅ | `scripts/v2/payment-sandbox-harness.mjs` |
| 真实微信支付小额实付/退款 | ❓ | staging 商户凭据、公网回调、微信平台侧报备均外部 |

---

## 6. V2-PAYOUT-INTEGRATION.md（47 行）

| 判据 | 判定 | 证据 |
|---|---|---|
| `WechatPayoutGateway` 已配置（非 Unconfigured） | ✅ | `server-v2/.../channel/WechatPayoutGateway.java` + `UnconfiguredPayoutGateway.java` |
| 出款双写账本 | ✅ | `feige-money` 模块账务 |

---

## 7. V2-PERF-MEASURE-GUIDE.md（190 行）

| 判据 | 判定 | 证据 |
|---|---|---|
| PERFORMANCE-BASELINE.md 阈值 | ✅ | `docs/architecture-v2/PERFORMANCE-BASELINE.md` 存在 |
| V2PerformanceBaselineIT | ✅ | `server-v2/feige-bootstrap/src/test/.../V2PerformanceBaselineIT.java` |

注：本文未引用 `scripts/v2/perf-*.mjs`（全仓无此文件），测量靠 IT 与真机，文档自洽。

---

## 8. V2-EXTERNAL-BLOCKERS.md（865 行，R-01~R-13 人工执行手册）

全部 7 项均为外部阻断（真集群/真凭据/真渠道/真中间件/人工签核），仓库内无法验证。文档引用的脚本全部存在：

| R 项 | 引用脚本/文件 | 判定 |
|---|---|---|
| R-01 部署/审批 | `verify-deploy.ps1`、`blue-green-deploy.ps1`、`.github/workflows/cd-v2.yml` | ✅ 脚本存在；❓真集群/GitHub Environments 外部 |
| R-02 五角色签核 | 人工 | ❓ |
| R-03 数据层 HA | `docs/architecture-v2/RPO-RTO.md §3.1` HA-1~5 | ✅ 文档存在；❓托管中间件外部 |
| R-04 真对象存储 | `backup-v2.sh`、`restore-drill.ps1` | ✅ 脚本存在；❓真桶外部 |
| R-05 真支付/通知/OSS/k8s | `payment-sandbox-harness.mjs`、`prove-alert-delivery.mjs`、`run-closure-gates.mjs`、`product-acceptance.mjs` | ✅ 脚本存在；❓真渠道外部 |
| R-09 凭据轮换 | `check-env-tracking.mjs` | ✅ 脚本存在；❓平台侧吊销外部 |
| R-13 三层白名单 | `callbacks-ingress.yaml`、`CallbackIpAllowlistFilter`、`callback-ip.inc` | ✅ 清单已接线；❓真 CIDR/真集群外部 |

文档自身明确写"fixture/local sink/单测都不等于外部真实验证"，证据边界写得很清楚，无虚判。

---

## 9. V2-LAUNCH-GUIDE.md（193 行）

| 判据 | 判定 | 证据 |
|---|---|---|
| §1.3 project.config.json appid 不能是 touristappid | ✅ | `apps/mini-program/src/project.config.json:5` 当前确为 `touristappid`，文档如实登记 |
| §1.3 subscribe.ts 本地模板 ID 占位表为空 | ❌ | `apps/mini-program/src/v2/shared/subscribe.ts:28` 注释明写"已移除本地模板 ID 占位表：模板 ID 一律由服务端渠道配置下发"。文档描述的"本地空表"已不存在，现在是服务端下发 |

- ❌ **F-W2-B-06（P3）**：§1.3 subscribe.ts 架构描述过期。本地占位表已删，模板 ID 走服务端 `subscribeTemplateIds` 接口。

---

## 10. V2-PRELAUNCH-INSPECTION-PLAN.md（418 行）

| 判据 | 判定 | 证据 |
|---|---|---|
| §1.4 迁移 V1-V52 | ❌ | 实际 Flyway 迁移 166 个文件、最新 V99。"V1-V52"是早期快照 |
| product-acceptance.mjs 真机 fixture | ✅ | `scripts/v2/product-acceptance.mjs` 存在；❓真机 attestation 外部 |
| zap-scan.yml | ✅ | `.github/workflows/zap-scan.yml` 存在 |
| i18n-check | ✅ | `scripts/v2/i18n-check.cjs` |
| subscribe.ts 模板 ID 占位 | ❌ | 同 F-W2-B-06，本地表已删 |

- ❌ **F-W2-B-07（P3）**：§1.4 "V1-V52 迁移"数字过期；实际 V99+。

---

## 11~14. 历史/runbook 文档（无判据）

- **V2-LOWCODE-PUBLISH-SYNC.md（76 行）**：低码发布同步 runbook，无发布门禁判据。
- **V2-LOWCODE-REBUILD-PLAN.md（187 行）**：低码重建历史计划，非当前判据。
- **V2-RELEASE-SMOKE-V77-V80.md（74 行）**：V77→V80 窗口历史冒烟记录，端口 8082 与 docker-compose 一致（`SERVER_PORT=8082`）。
- **V2-SCHEMA-ORPHAN-CLEANUP-2026-09-22.md（68 行）**：2026-09-22 历史清理记录。

这 4 份不构成当前发布判据，无需核对实现。

---

## 关键结论

1. **脚本侧门禁覆盖很全**：11 条门禁电池、backup/recovery/restore/closure/payment-sandbox/product-acceptance/prove-alert-delivery 全部有对应 `.mjs`/`.ps1`/`.sh` 文件，没有"清单写了但脚本不存在"的 P0。
2. **两个 P2 文档错误**：
   - `V2-RECOVERY-DRILL.md` 备份告警阈值写 900s 实际 1800s（值班会误判）。
   - `V2-EVIDENCE-POLICY.md` 7 天证据时效无自动化校验（PM 误以为有闸门）。
3. **P3 文档漂移**：restore-drill.ps1 解释器写错、subscribe.ts 架构描述过期、迁移版本号过期、RABBIT_CONCURRENCY/V2_OUTBOX_WORKER_ID 未进 .env.example。
4. **外部阻断项写得诚实**：EXTERNAL-BLOCKERS 文档明确区分"仓库内已实现"vs"真集群/真凭据外部"，没有拿 fixture 冒充外部证据，证据边界清楚。
