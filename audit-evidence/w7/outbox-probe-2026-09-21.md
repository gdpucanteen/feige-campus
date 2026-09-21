# W7 第六轮（2026-09-21）：认证审核页的诚实 UI 门 + 事件积压探针的三处真缺陷

工作树 `C:/Users/Admin/w7-smoke/tree-r6`（分支 HEAD 快照），后端进程 8092，
私有库 `feige_campus_v2_w7b`（3307 dev 容器），dev server 3110（本轮未用浏览器）。
所有读数都是当场实测，不是复述上一轮。

## 1. 前端：`expiresAt` 这个字段在 Web 侧不该存在

契约 `AdminReviewRequest.expiresAt` 有、服务端 `ReviewCommand` 没有这个分量（§29.11 已用真进程复现：
请求体带 `"expiresAt":"2027-06-30"`，落库 `expires_at = verified_at + 1 年`）。
按"没有服务端效果的控件不给"的口径，页面改成由登记表驱动：

- `capability.ts` 新增 `POST /api/v2/admin/verifications/approve#expiresAt`（kind=field，共 29 条）；
- `verification-review/index.vue`：`showExpiresInput = activeAction==='APPROVE' && EXPIRES_AT_GAP === undefined`，
  缺口存在时渲染 `el-alert` 说明理由；提交映射仍带 `expiresAt`（摘掉登记条目即可放开，不用改页面）；
- `verification-review/index.spec.ts`：新增用例断言"登记着缺口 ⇒ 不给输入框"，并保留"载荷映射仍转发 expiresAt"。

Vitest：`verification-review/index.spec.ts` 18 例 + `shared/capability.spec.ts` 8 例 = **26/26 绿**。

教训一条（第三次踩同一类坑）：`findComponent({ name: 'ElDatePicker' }).exists()` 在本页的
`createGlobalConfig()` 全量桩下**恒为 false**，变异（把 `showExpiresInput` 写死成 true）照样绿；
换成断言计算属性 `wrapper.vm.showExpiresInput === false` 之后变异才变红。

## 2. 后端：`JooqEventBacklogProbe` 三条聚合里的三处缺陷

`server-v2/feige-infrastructure/.../db/platform/JooqEventBacklogProbe.java`，
被 `EventBacklogGauges.refresh()`（@Scheduled 15s）喂四条 Gauge。

| # | 缺陷 | 现场证据 |
|---|---|---|
| A | outbox 的状态列/时间列写成 `state`/`create_time`（真列名 `status`/`created_at`；`state` 只有 inbox/死信/durable_job 用） | 未修 jar 的日志里 `grep -c 探针失败 = 76`，异常是 `BadSqlGrammar`，两条渲染出的 SQL 原文都在日志里；修后同一进程 `= 0`，且 `feige_v2_outbox_pending_count` 这条指标**第一次出现**（它按事件类型惰性注册） |
| B | 最老年龄用"派生表 + `fetchOne()`"，既没有 `MIN` 也没有 `ORDER BY` | 真 MySQL 上两条以上积压即 `org.jooq.exception.TooManyRowsException: Cursor returned more than one result`（IT 里种 3 条 PENDING 复现）；取到的还是任意一行而不是最老一行 |
| C | 派生列声明成 `Field<LocalDateTime>`，让 jOOQ 按 JVM 默认时区强转 | 用真 jOOQ + 真驱动（9.7.0）+ 生产口径 URL（`serverTimezone=UTC`）直接跑修复前的语句：库里 `2026-09-20T23:53:12` 读成 `2026-09-21T07:53:12`，年龄 **-26293 秒**，被"不输出负年龄"的守卫静默吞成 **0** |

A 是每 15 秒一次的异常；B、C 更坏——**不抛异常，直接撒谎**：真实积压时 RPO 判据报 0 秒。

活进程对照（同一私有库、同一条种子行 `w7.probe.check`，`created_at = UTC_TIMESTAMP(6) - 300s`）：

```
修复前 jar（08:01 构建，含 A 的列名修复）：
  feige_v2_outbox_pending_count            = 1.0
  feige_v2_outbox_oldest_pending_seconds   = 0.0     ← 库里那行年龄已经 2181s
  日志 "探针失败" 次数                       = 0     ← 没有任何异常提示
修复后 jar（08:32 构建，A+B+C 全修）：
  feige_v2_outbox_pending_count            = 1.0
  feige_v2_outbox_oldest_pending_seconds   = 2448.0 ← 与 UTC 时钟差一致且继续增长
  日志 "探针失败" 次数                       = 0
  自证加载的是新构件：fat jar 里 feige-infrastructure 的 class 含 "min({0})"、不含 "min_created"
```

## 3. 第 4 处：排空的分组 Gauge 不会归零（缺陷在 `EventBacklogGauges`，不在探针）

修完 A/B/C 之后，顺手把种子行删掉想看"恢复"长什么样，结果活进程给出：

```
库里 PENDING/PUBLISHING 行 = 0（已排空）
feige_v2_outbox_oldest_pending_seconds = 0.0   ← 正确
feige_v2_outbox_pending_count          = 1.0   ← 停在最后一次非零读数
```

`refresh()` 只把本次 GROUP BY **返回的** key 写进 Gauge。可"这次没返回这个类型"恰恰意味着
它的积压已经清空，被当成"没有新数据"跳过的后果是：这条指标永远停在排空前的读数——
告警下不去，"已经恢复"这件事也无法在监控上被证明。同病的还有
`feige_v2_dlq_open_count`（描述里写着"必须人工归零"）和 `feige_v2_durable_job_state`。

修法：三组分组聚合统一走 `applyByType(live, fresh, registrar)`——写新值，再把本次
`fresh` 里没出现的 key 归零。全仓只有这一个类在用这种"快照容器 + 惰性注册 Gauge"的桥
（`MicrometerEventBusMetrics` 绑的是单个 AtomicBoolean，没有按 key 膨胀的问题）。

修复后的活进程同一套动作：

```
已种下：w7.probe.check=PENDING 年龄=300s
  积压中：   pending_count=1.0   oldest_pending_seconds=307.0
  排空后：   pending_count=0.0   oldest_pending_seconds=0.0
```

单测 `EventBacklogGaugesTest` 补 `drainedKeysResetToZero`（一个已排空的类型 + 一个仍在积压的
类型 + 死信 + durable_job 四个读数）：3/3 绿。变异检验把归零那半段拿掉：
`Tests run: 3, Failures: 1`，红在 `[已排空的类型]` 那句断言。
还原脚本 re-insert 时多塞了一个空行，sha1 字节核对当场报 MISMATCH——这一步救了场。

## 4. 为什么既有单测抓不到，以及补了什么


`JooqEventBacklogProbeTest` 用的是不校验 schema 的假 DSL，原先只断言 `from \`outbox_event\`` 与
` in (?, ?)` 这种片段——列名、形状、时区三件事全在断言面之外（它甚至把 `create_time` 写进了
预置行的字段名里）。现在：

- 单测补 `where \`status\` in (?, ?)`、`min(\`created_at\`)`、`doesNotContain("\`create_time\`")`，
  预置行改喂真驱动那个形状（`Object` 列 + `java.sql.Timestamp`）：**5/5 绿**。
- 新增 `EventBacklogProbeIT`（`@Tag("integration")`，真 MySQL 8.4 + 真驱动 + 真 Flyway）：
  按类型分组只算 PENDING/PUBLISHING 且年龄取最老一条（PK 顺序刻意让"取第一行"读到最新那条）、
  空表读 0、单条积压读自己的年龄、**生产 URL 形状（`serverTimezone=UTC`）下再读一次**、
  inbox/死信/durable_job 三组聚合在真 schema 上可执行：**5/5 绿**。
- 变异检验（把方法退回修复前的派生表形状，其余不变；sha 前后字节核对一致）：
  `Tests run: 5, Failures: 1, Errors: 1` —— `readsRealOutboxColumns` 抛 `TooManyRowsException`（B），
  `ageUnderProductionJdbcUrlShape` 断言失败 `Expecting actual: 0L to be between: [3600, 3660]`（C）。
  另外三条在变异体上仍绿，正好说明：只有带生产 URL 参数的那一条能钉住 C。
  还原按字节核对（sha1 前后一致），不用 `git checkout`。

### 4.1 环境差异型假绿（本轮最值钱的教训）

Testcontainers 的默认 URL **不带** `serverTimezone=UTC`，连接时区就等于 JVM 时区（本机 Asia/Shanghai），
+8h 的挪移在"驱动写入"和"探针读取"之间恰好互相抵消——所以修复前的形状在这套 IT 里
**能过**，而在生产配置下读 0。第一版 IT 四条全绿时我以为事情已经证完，直到活进程读数仍是 0。
结论：时间语义的 IT 至少要有一条使用**生产口径的连接参数**，否则那把尺子本身是歪的。

## 5. 本轮门禁（主工作树逐条跑，退出码各自记录）

| 门禁 | 结果 |
|---|---|
| `vue-tsc --noEmit`（apps/admin） | 0 |
| `scripts/check-test-anti-patterns.mjs` | 0 |
| `scripts/v2/check-contract-sync.mjs` | 0 |
| `scripts/v2/assert-v2-only.mjs` | 0 |
| `scripts/check-admin-routes.mjs` | 0 |
| `scripts/check-api-route-sync.mjs` | 0 |
| pre-commit（eslint --fix + `check-frontend-bugs.mjs`） | 通过，0 错误（156 条 BUG-4 提示是既有的 i18n 欠账，非本轮引入） |
| SpotBugs `-Pci`：feige-infrastructure | **BugInstance size 0** |
| SpotBugs `-Pci`：feige-bootstrap（第 4 处改动的模块） | **BugInstance size 0** |
| SpotBugs `-Pci`：整 reactor | 卡在 feige-platform 的 `AiApplicationService$AiUsagePage:528`（EI_EXPOSE_REP / EI_EXPOSE_REP2 两条），W4 在飞文件、§34 已登记同两条，不是本轮改动（用 `-Dspotbugs.failOnError=false` 放行后 upstream 全 0） |
| Vitest（admin） | verification-review 18 + capability 8 = 26/26 |
| 单测 `JooqEventBacklogProbeTest` | 5/5 |
| 单测 `EventBacklogGaugesTest` | 3/3（变异去掉归零那半段 → `Failures: 1`，红在 `[已排空的类型]`） |
| IT `EventBacklogProbeIT`（真库） | 5/5 |

没有跑的东西也说清楚：全 reactor `mvn test` 没跑（W1/W4 正在改 `AiApplicationService`、
`RabbitEvent*`、`DomainEventEnvelope`，此刻整仓读数不属于我）；`pnpm lint` 没跑（会 `--fix` 改写
并行会话的文件）。

## 6. 边界与未做

- 没动指标名、`OBSERVABILITY.md` 与 `docker-v2/monitoring/rules/v2-alerts.yml`：名字与语义都没变，
  变的是"以前恒 0"这件事，不构成契约变更。
- inbox / 死信 / durable_job 三组只加了"真 schema 上可执行"这一层保护，没有各自的语义断言。
- 探针仍是 15s 拉模式 + 失败保留上次快照；本轮没碰这套策略（"显示旧值 vs 显示消失"是既有决定）。
- 更正 §29.12 末尾一句："（要么补组件级用例，要么等……）"里"补组件级用例"这件事其实早就有
  ——载荷映射用例如 §1 所述仍在。当时的准确说法是：浏览器里点不到日历面板 ⇒ **填值路径未验**，
  而不是"没有用例"。
- 截图/视觉基线、V2 管理端 i18n：仍未做。
- 协作面两条（详见台账 §29.13(8)，都登记不改写历史）：我的两次 docs 提交分别带走了
  W3 的 §46 与 W1 的 §47（内容未丢，作者记错了）；提交 (8) 之后别的会话把台账整文件按自己
  的旧缓冲重写，抹掉了我刚提交的 15 行——已按 HEAD 恢复工作树（恢复前逐条核对：该路径
  工作树与 HEAD 的差异恰好只有我那 15 行的缺失，没有别人的未提交内容）。

## 7. 种下数据的处置（本轮已全部走完，逐条可核）

- 认证行 `01a0c13c…`（label=E，第五轮直接按仓库自己的 AAD/GCM 口径种进去的 PENDING 行）：
  走管理端 `POST /api/v2/admin/verifications/{id}/reject` 处置，**200 → status=REJECTED**，
  队列复查 `处置后待审核剩余：0`；留审计轨迹，不删行。
- `w7.probe.check` 的 outbox 种子行：两次实验（修复前/修复后）用完即 `DELETE`，
  库里 `剩余 PENDING/PUBLISHING 行 = 0` 已复核。IT 用的是 Testcontainers 自己的临时库，不落这里。
- 两个私有库（`feige_campus_v2_w7` / `_w7b`）、dev 容器、端口 3100 上别人的 dev server：按既有约定保持不变。
- 8092 / 3110 进程、`tree-r6` 工作树：本轮结束时回收。
