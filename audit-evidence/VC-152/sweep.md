# VC-152 清扫轮（§8 Bug 检查阶段）——L6 半区：server-v2 交易与资金

负责人：L6/zcode。清扫范围按 §8.1 指派：**P-5 并发写路径**（L3+L6 中 L6 半区）与
**P-2 环境身份依赖**（L1+L6 中 L6 半区），落点全部在本人名下模块（server-v2）。
运行环境：Node v22.18.0（探针）；隔离树 fg-L6-campus，分支 qoder/L6-0921，基 HEAD=234e3f5b。
**结论先行：两探针合计 31 处命中，逐条定性后 0 处实质缺陷**；另将 §6/§10/§23.5-4 三处
`ConcurrentRefundTest` 历史疑点定性关闭（无代码改动）。

## P-5 并发写路径（脚本 `p5-concurrent-writes.mjs`，输出 `p5-hitlist.txt`）

- 运行时间戳：2026-09-20T19:55:40Z（UTC）/ 2026-09-21 03:55 +08:00。
- 分母：feige-infrastructure `*Repository.java` **55 个**；`dsl.update(` 调用点 **69 处**；
  `FOR UPDATE / SKIP LOCKED` 落点 **5 处**（money 幂等领取 ×2、money durable job 租约 ×2、
  platform durable job 租约 ×1——多副本 worker 的 SKIP LOCKED 双防在位）。
- 机械判读：44 处带显式守卫（版本/状态/余额链/attempts 锚）；**25 处进人工定性**。

### 25 处逐条定性（命中≠缺陷）

| # | 定性 | 处数 | 明细 |
|---|---|---|---|
| A | **语义 CAS 锚在位**（状态机期望态 / `*_AT IS NULL` 首写者锚 / 租约可领取锚） | 22 | reservation release+consume（`STATE.eq(ACTIVE)`，:139 处注释即 CAS 声明）；content/money 幂等完成（`SNAPSHOT.isNull()`/`COMPLETED_AT.isNull()`）；share grant 撤销 ×2（`REVOKED_AT.isNull()`）；dead letter 期望态（`stateForVersion(expectedVersion)`——探针正则漏识别，人工判为有守卫）；callback inbox（`PROCESS_STATE.eq(PENDING)`，「并发回调只有一方写结论」）；money durable job 结单（`STATE.in(OPEN_STATES)`）与领取（`claimableState(now)` 租约锚）；admin export job（`STATE.eq(expectedState)`）；platform inbox（`STATE.ne(PROCESSED)` + attempts 同源锚，§8 CAS 修复在位）；page release ×2（`expectedState`/`PUBLISHED`）；term supersede（`SUPERSEDED_AT.isNull()`）；DM 已读（`READ_AT.isNull()`）；关注撤销 ×2；通知已读 ×2；反应撤销 ×2 |
| B | **单写方仲裁背书**（无显式 WHERE 锚但写方唯一） | 1 | commerce 幂等完成 `JooqIdempotentCommandRepository:113`：claim 行由 unique key insert 仲裁（撞键走 `existingOrReject`），完成只可能由唯一 claimant 在同一请求事务内到达；判重读路径按 §17 已补 FOR UPDATE（money/platform 同族在位） |
| C | **良性 last-writer-wins** | 1 | credential `LAST_USED_AT`（`JooqCredentialRepository:226`）：末次使用时间戳的触摸写，并发登录互覆无业务后果；安全敏感事实（凭据本体）另有版本守卫路径 |
| D | 探针自身改进项（非仓内缺陷） | 1 项 | 守卫正则未含 `expectedState/expectedVersion/claimableState`，致 2 处已守卫写被误列命中；本轮以人工定性纠正，后续探针迭代补模式 |

**P-5 结论：0 处实质缺陷。** 先查后写不同事务 / 无锚 UPDATE 的 §8.1 担忧在 server-v2 仓储层未复现；
「判重后写入」路径与 5 处 FOR UPDATE/SKIP LOCKED 落点一一对应。
边界声明：本探针覆盖仓储层 UPDATE；应用服务层内的读改写依赖聚合版本与 UnitOfWork 纪律
（§16.4），未做机械化扫描（服务层方法级数据流扫描留待后续轮，方法论见命中清单备注）。

## P-2 环境身份依赖（脚本 `p2-env-identity.mjs`，输出 `p2-hitlist.txt`）

- 运行时间戳：2026-09-20T19:55:40Z（UTC）/ 2026-09-21 03:55 +08:00。
- 分母：server-v2 全部 .java **801 个 / 125,125 行**（main+test，排除 target/）。
- 命中 **6 处，逐条定性后 0 处缺陷**：
  - `WechatPayGateway.java:462`（main）：`split("\r\n|\n|\r")` ——三态宽容解析，
    恰是"不依赖换行符形态"的正确写法（对账单渠道报文解析），非缺陷；
  - `WechatPayGatewayTest.java:252-255,282`（test ×5）：CSV 夹具显式写字节级 `\r\n` ——
    渠道对账单的**协议行界事实**，是"显式构造"而非"隐式依赖平台换行符"，非缺陷。
- `user.name/机器名/本机地址/默认字符集 I/O/Locale.getDefault/绝对路径/用户目录` 七类模式
  在 801 文件中 **0 命中**（对照：approval 侧 NEW-86/NEW-87 各只修过撞见的一条，
  server-v2 侧本轮枚举为干净——这个 0 也是清单）。

## ConcurrentRefundTest 历史疑点定性关闭（§6 待查 P0 候选 + §10 flaky + §23.5-4 专项）

- **成因已定性**：§6 记录的「并发结算偶发两个调用方都拿到成功结果（资金事实仍唯一，未解释成因）」
  = 结算命令的 **at-least-once 幂等重放语义**——落败方按幂等键原样重放首次结果
  （`fundsMovedNow=false`、0 分录），与「资金只动一次」不矛盾。旧断言按
  「成功响应恰好 1 个」判定，与重放语义冲突，即为偶发翻红的来源。
- **判据已固化**：现测试断言改为「`fundsMovedNow` 的成功恰好 1 次 + 所有成功指向同一结算事实 +
  落败方只能是 ALREADY_DONE/OPTIMISTIC_LOCK_CONFLICT」（`concurrentIdenticalSettlementSettlesOnce`），
  台架为 latch 起跑 + 阻塞式 `future.get(20s)`（无 busy-wait）。
- **稳定性实测**：连跑 **5 × 5**（`mvn -o test -pl feige-money -Dtest=ConcurrentRefundTest`）：
  每轮 `Tests run: 4, Failures: 0, Errors: 0`，5/5 全绿（2026-09-21 03:5x +08:00，隔离树）。
- **处置建议**：§23.5-4「ConcurrentRefundTest awaitAll 台架竞态专项」可关闭（成因=断言语义，
  现判据已固化 + 5×5 稳定）；EXECUTION-STATUS §1 Task 7 行同步改写。无代码改动。

## 清扫完成定义自检（§8.3）

- 脚本 ✓（两个 .mjs，可独立复跑：`node audit-evidence/VC-152/p<5|2>-*.mjs <repo根>`）；
- 运行时间戳 ✓（hitlist 首行）；分母 ✓；命中清单 ✓（0 实质缺陷，31 处逐条定性在案）；
- 命中项立卡 ✓（无需立卡——0 缺陷；探针改进项留在本文件，不顺手改生产代码）；
- 边界：P-5 限仓储层；P-2 限 server-v2（approval 半区归 L1）。

## 【收回声明】2026-09-21 04:3x +08:00 —— ConcurrentRefundTest「已定性关闭」结论被证伪

本文件上文"ConcurrentRefundTest 历史疑点定性关闭（…连跑 5×5 全绿）"的结论**不成立，公开收回**：
同日的全量单测（`mvn -o clean test`，11 模块负载条件）中该用例真实翻红
（`concurrentIdenticalSettlementSettlesOnce:164 恰好一次真实资金移动`，transcript 见
`audit-evidence/VC-154/red-before-fix.txt`）。教训按 §4 判据 7 记录：**单跑稳定 ≠ 全量稳定**，
5×5 单跑样本不足以关闭一个负载相关的 flaky。

真正根因（VC-154）：`MoneyWorld.unitOfWork = Passthrough` 无法建模事务隔离与回滚——并发线程
读到彼此未提交的中间态（REQUESTED 未 SETTLED 的在途结算单）后双双投递分录；生产上该竞争由
READ COMMITTED + 行锁 + 唯一键 + 失败回滚裁决。修复 = MoneyWorld 换串行化事务替身
（详见 HANDOFF §25.7）。"恰好一次资金事实"这个性质本身在生产语义下成立，翻红是台架失真。
