# V2 切换台本与生产 runbook（Task 15/16 预备，卡 VC-173）

> 状态：**台本 + 判据可执行；执行本身待环境**。本文不声称任何一步"已经跑过"。
> 本轮（2026-09-21，L8）实测到的东西写在 §1 与 §7，没实测的一律标 `⬜待环境`。
> 编排命令的正身是 `scripts/v2/blue-green-deploy.ps1`（一次性切换，**不是蓝绿**），本文是它的使用台本。

## 0. 三条先说清的口径

1. V2 是**一次性切换**，没有蓝绿/灰度/影子流量/回切旧运行环境。唯一失败处置是
   「保持或恢复关闭 V2 写入口」+「按经账本校验的 V2 快照恢复」（`restore-drill.ps1`）。
   任何"切一半发现不对就切回去"的设想在本仓不成立 —— V1 与 V2 共用一套业务事实的两份写入形状。
2. 停写 ≠ 停读。停写窗口内读路径必须全程可用（`V2GatewayGateFilter` 只拦 POST/PUT/PATCH/DELETE）。
3. **支付回调在停写与版本闸门下都豁免**：回调是渠道对既成事实的通知，拒收会让用户已付的钱找不到归属，
   只能靠对账人工补。所以"停写"不包括回调，这一条是设计而非遗漏。

## 1. 前置门禁（今天就能执行，本轮已实测）

| # | 命令 | 本轮结果（2026-09-21） | 通过判据 |
|---|---|---|---|
| 1 | `cd server-v2 && mvn -B -ntp test` | **BUILD SUCCESS，11 模块 1550 例全绿** | 退出码 0 |
| 2 | `powershell -File scripts/v2/verify-deploy.ps1 -Environment staging` | **FAIL 1 项 / PASS 59 项** | 0 FAIL 才能进窗口。当前唯一 FAIL 见 §7 的 B-1 |
| 3 | `node scripts/v2/check-schema-catalog.mjs` | 见 §7（本轮未复跑，沿用台账 22/110/0） | `problems=0` |
| 4 | `node scripts/v2/assert-v2-only.mjs` | 本轮未复跑 | `hits=0` |
| 5 | `node scripts/v2/v1-blast-radius.mjs --selftest` | **通过**（5 类计数 + 分母均可失败，2 条反向用例） | 退出码 0 |
| 6 | `node scripts/v2/verify-import-parity.mjs --selftest` | **通过**（16 条坏样本全判红、2 条干净样本全绿） | 退出码 0 |
| 7 | `node scripts/v2/v1-blast-radius.mjs` | V1_CODE 998 文件｜/v1 路由 118｜含 `/v1` 字面量的外部文件 109｜仍指向 `server/` 的构建描述符 7｜V1 清点表在 V2 无同名表 **127/127** | 只读清点，无通过/失败 |

第 7 行的最后一个数字是本轮新量到的事实，它决定了 Task 14 的形状：
**V1 清点出来的 127 张表，没有一张在 V2 迁移里以同名存在**（V1 全线 `bbs_*` 前缀、V2 用语义名）。
也就是说逐表导入没有一张能靠改名糊过去，每张表都要一份显式的字段映射 + 校验断言。

## 2. 停写窗口时长预算

时长由 ETL + 逐表校验决定，不由"预计 30 分钟"决定。落地做法：

1. 先在 staging 用**生产量级的快照**跑 `restore-drill.ps1` + Task 14 导入，记录每表耗时；
2. 停写预算 = 实测 ETL 墙钟 × 1.5 + 校验时间 + 5 分钟人工确认，**向上取整到 15 分钟**；
3. 预算未定之前不得排生产窗口。`⬜待环境`：本机无生产量级源库，本轮给不出这个数。

窗口内必须持续打印的两件事：闸门实际状态（写探测）与未投递 outbox 深度
（`feige_v2_outbox_pending_count` —— 该指标**当前未注册**，见 §7 B-2）。

## 3. 支付暂停策略

| 面 | 停写窗口内的行为 | 依据 |
|---|---|---|
| 支付回调（`/api/v2/callbacks/**`） | **继续接收并处理** | 闸门豁免集 `gateExemptPaths`；`GatewayGateAndTraceFilterTest#callbacksAreAlwaysAccepted` 已钉成契约 |
| 用户主动支付/退款/提现（POST） | 拒绝 503 + 10007 `WRITE_FROZEN`（retryable=true） | `V2GatewayGateFilter` |
| 已受理未决的资金任务（durable job） | 继续跑完，不新起 | 资金出口在 `feige-money` worker；窗口前须确认积压已清空 |
| 对账/查单类只读 | 全程可用 | 只拦写方法 |

**开窗前的硬前置**：`money` 侧 durable job 积压为 0 且无 `AUTHORIZED` 未决支付。
判据命令 `⬜待环境`（需要可用库）。

## 4. 公告与客户端强更

版本闸门会把低于 `MIN_CLIENT_VERSION` 的请求一律 426 `CLIENT_UPGRADE_REQUIRED`。
因此窗口前必须：

* [ ] 确认线上小程序/管理端的最低在架版本 ≥ 将要设置的 `MIN_CLIENT_VERSION`；
* [ ] 发出升级公告（**文案由产品定，本文不代拟**；需要填的槽位见下）；
* [ ] 给未升级用户留出足够的强更引导时长。

公告槽位（不要由工程侧填内容）：
`渠道＝___`、`时间窗＝___（含时区）`、`影响面＝只读可用/暂不可下单___`、`恢复判据＝___`、`兜底联系＝___`。

## 5. staging 全量演练台本（Task 15）

每一步都要落一个证据文件到 `audit-evidence/task-15/`，**没有证据文件的步骤视为未做**。

| 步 | 动作 | 判据 | 失败处置 |
|---|---|---|---|
| S1 | 冻结 staging V1 写入，记录 binlog/GTID 位点 | 位点写入证据 | 中止（无位点=无法证明快照完整） |
| S2 | 导出加密快照 + sha256 + manifest | `backup-v2.sh` 产物三件齐 | 中止 |
| S3 | 导入隔离库 `feige_campus_v2_drill*` | `restore-drill.ps1` 退出码 0 | 中止；**禁止**导入非 drill 前缀库 |
| S4 | 跑 §1 的 1/2/3/4 四条门禁 | 全绿 | 中止 |
| S5 | Task 14 逐表导入 + `verify-import-parity.mjs` 全表 | 七类判定 0 差异 | 差异常驻留，不自动抹平；出人工清单 |
| S6 | `blue-green-deploy.ps1 -Environment staging -DryRun` 全步打印 | 退出码 0 | 中止 |
| S7 | 真实停写 → 写探测确认 503 → 开写 → 探测确认 404 | 两个状态都观测到 | 立即关写入口，退出码 17 |
| S8 | 故障注入：kill 一个副本观察读路径、重投一条死信、回放一个回调 | 无重复事实、无丢投 | 记录，不阻塞演练结论 |
| S9 | 快照恢复演练（PITR） | RPO/RTO 达到 `RPO-RTO.md` 目标 | 未达标要在结论里写明，不得"基本达标" |

`⬜待环境`：S1~S9 全部需要可用 staging + Docker/K8s 集群，本轮未执行任何一步。

## 6. 生产一次性切换 runbook（Task 16）

签字栏为空即禁止执行。

| 时点 | 动作 | 负责 | 判据 |
|---|---|---|---|
| T-7d | §1 门禁全绿 + §5 演练报告交齐 | 工程 | 报告路径写进本文 |
| T-7d | 停写时长预算定稿（§2） | SRE + 工程 | 有实测依据 |
| T-3d | 公告发出、最低客户端版本确认（§4） | 产品 | 在架版本截图 |
| T-0 | `verify-deploy.ps1 -Environment production` 0 FAIL | 工程 | 退出码 0 |
| T-0 | 停写 → **写探测到 503** 才算生效 | SRE | 两条读法一致（§1 of k8s README 第 6 节） |
| T-0 | 支付暂停前置核对（§3） | 支付 | 积压=0 且无未决 |
| T+ | ETL → 逐表校验 → `health/ready`=200 | 工程 + DBA | 七类判定 0 差异 |
| T+ | 开写 → **写探测到 404** 才算开成 | SRE | 两条读法一致 |
| T+2h | 6 条 PromQL 高频巡检 | SRE | 见 `OBSERVABILITY.md` 第 4 节；指标未注册前**这一格不能签**（§7 B-2） |
| T+24h | 值守结束评估 | 全体 | 任一资金事实异常 → 关写入口 + `restore-drill.ps1` |

## 7. 阻塞清单（待环境 / 待实现）—— 每条都可被下一人直接执行

| # | 阻塞 | 缺什么 | 谁能给 | 不给的后果 |
|---|---|---|---|---|
| **B-1** | `/api/v2/admin/migrations/status` 无实现，且**按此路径实现也不可用**：该前缀要鉴权，发布脚本发的是匿名 GET ⇒ 必然 401 | 一个只读迁移状态端点，应落在 `/api/v2/health/` 下（免鉴权 + 闸门豁免），并同步改 `FEIGE_V2_MIGRATION_PROBE_PATH` 与 `blue-green-deploy.ps1` 第 4 步 | L8（交付面）+ L6（Flyway 事实的归属层） | `verify-deploy.ps1` 判红，切换窗口进不去（fail-closed，是好事）；但**生产切换也做不完** |
| **B-2** | `OBSERVABILITY.md` 第 3 节的 14 个 `feige_v2_*` 指标，生产侧注册数 **0/14**（逐名 grep 实测） | 指标埋点 + 标签口径（该文档明确禁止把 `tenantId/actorId` 当 label） | L8（web/infrastructure 埋点）+ L6（资金侧） | 观察窗口的 6 条 PromQL 全部无数据；`absent()` 类告警会把"没人埋点"报成"链路停摆"，§6 的 T+2h 一格无法签核 |
| **B-3** | V2 应用仍不能真实起服务（`money` 等适配器缺口） | 上游 L6 交付面 | L6 | 本轮所有 Java 侧修复只有单测与静态门禁级证据，**没有真进程冒烟级证据** |
| **B-4** | staging / 生产环境、源库、真机凭据 | 环境与账号 | PM / SRE | §5、§6 全部无法执行 |
| **B-5** | `check-contract-sync.mjs` 在 HEAD 上即判红 1 项：`STALE_ALLOWLIST: 响应体漂移已降到 0，请把 RESPONSE_DRIFT_MAXIMUM 同步改小` | 把棘轮常数同步到 0（一行） | **L7**（该脚本归属 L7，L8 不代改） | 契约门禁长期红 ⇒ 被忽略，是本轮最容易复发的假绿源 |
| **B-6** | `EXECUTION-STATUS.md` §0 仍写"Docker 守护进程未运行"，而 §8~§12 记录了 63 条真库 IT | 重写 §0/§1（本文档 §6.4 已派给 L6） | L6 | 后续每一轮都照过期环境表派工 |

## 8. 回滚写法

* 本轮（VC-170~VC-174）全部改动落在 `feige-web` / `feige-bootstrap/application.yml` / `k8s-v2` /
  `scripts/v2` / `docs/evidence`，**不含数据变更、不含迁移脚本**，回滚 = `git revert` 单个提交即可。
* 唯一要连带注意的是 `application.yml` 那两行（`write-gate-file` 绑定、`group.readiness.include`）：
  回滚它们会让 `verify-deploy.ps1` 第 6 节的三条新判据重新变红。这是**期望行为**，
  不是回滚不干净 —— 谁回滚谁就要重新回答"停写到底生不生效"。
* 切换窗口本身没有"回滚"，只有"关写入口 + 按校验过的快照恢复"（§0 第 1 条）。

## 9. 如何复跑本文所有数字

```bash
export PATH="/c/Users/Admin/node22/node-v22.18.0-win-x64:$PATH"   # Node v22.18.0
# 树身份：隔离工作树 = 分支 qoder/L8-0921，基线 234e3f5b（codex/v2-foundation）+ 本会话改动
cd /c/Users/Admin/AppData/Local/Temp/fg-L8
cd server-v2 && mvn -B -ntp test                       # §1-1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/v2/verify-deploy.ps1 -Environment staging   # §1-2
node scripts/v2/v1-blast-radius.mjs --selftest         # §1-5
node scripts/v2/verify-import-parity.mjs --selftest    # §1-6
node scripts/v2/v1-blast-radius.mjs                    # §1-7
node docs/evidence/VC-171/mutate-VC-171.mjs            # 判定力：9 条变异必须全被检出
```

JVM：`java -version` = Temurin 21.0.11；Maven 3.9.16；Docker 29.8.0（本轮 Task 3 真库复跑用它）。
