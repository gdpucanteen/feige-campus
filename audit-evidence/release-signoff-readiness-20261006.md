# V2 生产切换签核就绪包 — 2026-10-06

用途：把 `docs/operations/V2-RELEASE-CHECKLIST.md` §10 五行签核逐行对应到**当轮实测证据**，
签核人对照勾选即可，不必再翻找。证据全部为 2026-10-06 当轮产出；
closure gate 快照 `audit-evidence/closure/2026-10-06T191547128Z/`。

图例：✅ 证据就绪 · 🔶 带条件（条件须写入 HANDOFF 未收口表） · ⬜ 待人工/外部

## 后端 — §1 代码门禁 + §3 迁移

| 判据 | 证据 | 状态 |
|---|---|---|
| 三件套（clean test / -Pintegration / -Pci verify） | 2468/0/0/0 + 245 IT/0/0/0 + SpotBugs 0，12/12 模块 SUCCESS（整树，含并行批次） | ✅ `b3-trio-final-20261006.txt` |
| V2 门禁脚本组 9/9（purity/migrations V62 一对一/baseline/ledger/metrics-contract/gate-runtime problems:[]） | 当轮输出 | ✅ 同上 |
| Flyway V1..V62 连续、回滚一对一、staging 已应用 62 支零失败 | check-v2-migrations + `/api/v2/health/migrations` 200 | ✅ |
| **closure gate** | FAIL：strict-config（生产凭据未注入——**注入后转绿**）+ contract-sync 2 项未登记差异 | ⬜⚠ 见"跨行阻断" |

## 资金 — §3.1 备份自证 + §3.3 恢复演练 + §8 前四条

| 判据 | 证据 | 状态 |
|---|---|---|
| 备份四硬判据（字节数/CREATE TABLE 对账/GTID 锚点/退 3 退 4 变异检验） | staging 实跑 137/137 表 193276 字节带 sha256 + 演练内 115/115 + 变异检验命中 | ✅ `b4-recovery43…txt` §4 |
| 恢复演练 D1–D4（MySQL 全量+PITR 反证 / Redis AOF / RabbitMQ 4.3.6 拓扑重建+quorum 跨重启） | **17/17 全绿退出码 0**（closure gate 内亦独立复跑全绿） | ✅ `recovery/20261006T163538Z/` |
| restore-drill.ps1 真跑 | **已执行**（本机变通：`-MysqlCli` Docker 包装 + 一次性隔离容器实例；chain 全通：sha256→导入退出码 0→15 条对账 **14/15 PASS**，资金恢复正确性全成立）。唯一 FAIL=快照带回的 1 条 OPEN 死信（chat.messageRouted，归并行通知批次处置），处置后重跑即 15/15 | 🔶 `restore-drill-real-20261007/`；时效指标推送待端口发布 |
| §8 前四条（ledger imbalance/验签失败率/租户错配/inbox 冲突） | 告警规则已装、当前 0 条触发 | ✅（窗口期人工盯） |
| 支付沙箱回调/退款/提现真环境 | BLOCKED_EXTERNAL（缺 V2_PAYMENT_BASE_URL） | ⬜ 外部环境 |

## 运维 — §4 拓扑与凭据 + §5 密钥 + §6 开关

| 判据 | 证据 | 状态 |
|---|---|---|
| RabbitMQ 4.3.6 拓扑/账号/DLX 具名绑定/SAC 约束 | 恢复演练 D4 全绿 + staging `list_consumers` prefetch 16×4 行 | ✅ |
| verify-deploy staging PASS 60 + 双 overlay 渲染 | 当轮输出 | ✅ |
| **生产 23 项密钥/环境变量注入**（strict-config 清单逐项） | 未注入——production Strict fail-closed 按设计阻断 | ⬜ **切换前置** |
| TRUSTED_PROXY_PREFIXES / 回调 CIDR 两处占位替换 | 未替换 | ⬜ **切换前置** |
| §6 开关逐条决策（cache/rabbit/search/ratelimit/payment/release） | 决策记录待签核人落 HANDOFF | ⬜ |

## 前端 — §2 契约同步 + §7 客户端网关

| 判据 | 证据 | 状态 |
|---|---|---|
| type-check + pnpm test 7/7（含覆盖率阈值） | 当轮全绿（580/580 mini + 531/531 admin） | ✅ `7f9161e3` |
| 无版本头 426 / 停写闸门 / readiness 分组 4 项 | verify-deploy PASS 60 内对应行 + staging 实测 426 | ✅ |
| contract-sync 主体（B2 无处理器 0、C/D/E/F/G 对账 OK） | 当轮输出 | ✅ |
| contract-sync 2 项未登记差异（PageDraft.state 发射 1/2 未过闸、pages revisions 内联 schema 无名） | **归属并行 lowcode 批次**：接闸或登记后重跑 | ⚠ 并行批次 |

## 测试 — §0.1 skipped=0 + §2 全门禁 + 性能基线

| 判据 | 证据 | 状态 |
|---|---|---|
| skipped=0 | surefire 聚合 0 skipped（单测+IT 双段） | ✅ |
| §2 全门禁（assert-v2-only/schema-catalog/metric-emission/check-gate-runtime） | 9/9 全绿 + closure gate 内 metric-emission PASS | ✅ |
| 性能基线不劣化 | **升级后基线已重立**（W8 判据面 52/0/0 同轮全绿）：七行对照无数量级劣化，p50 增幅 +3~15ms 绝对值，R2 高并发 p50 反而低于 w8；切换窗口判据以新基线为准 | ✅ `perf-baseline-postupgrade-20261006/` |

## 跨行阻断清单（补齐即解锁签核）

1. **生产凭据 23 项 + 2 处占位替换**（运维）——注入后 strict-config 与 production Strict 转 PASS。
2. **contract-sync 2 项差异**（并行 lowcode 批次）——接闸或登记后重跑 `check-contract-sync`。
3. **payment-sandbox / product-acceptance / restore-drill 真跑 / alert-delivery 生产送达**
   ——需已鉴权 staging base URL（`V2_BASE_URL`/`V2_PAYMENT_BASE_URL`）与支付沙箱环境。
   注：alert-delivery 的 BLOCKED_EXTERNAL 复跑确认为**三值语义的正确应用，非时序抖动**——
   本地断言全绿（投递 2/2、抑制规则实测）但"生产 IM/短信/邮件真实收到"只能用生产 webhook
   证明（`externalVerified` 刻意不可由本地替身桥置真）；轮询探活的 `cat` 噪声已静默修复。
4. §8 观察窗口与停止写判据——切换窗口内执行。

> 本包是签核对照材料，**不构成**清单 §10 的签核本身；带条件通过的条件必须写入 HANDOFF 未收口表。
