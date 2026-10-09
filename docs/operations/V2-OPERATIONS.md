# V2 运维手册（W8-7）—— 按症状查，不按模块查

> 适用对象：`server-v2` 这套 V2 应用（`feige-campus-v2`，端口 8092，库 `feige_campus_v2`）。
> **当前事实只适用于 V2。** [`KNOWN-ISSUES-AND-OPS.md`](./KNOWN-ISSUES-AND-OPS.md) 是旧应用历史归档，不是 V2 运维依据。V2 没有旧应用的兼容路由、旧持久层或蓝绿回切路径；发布和恢复分别以 `V2-RELEASE-CHECKLIST.md`、`V2-RECOVERY-DRILL.md`、`docker-v2/` 和 `k8s-v2/` 为准。
>
> 每条都写"为什么会这样 + 怎么一步确认"，不写"应该重启试试"。
> 标注「实测」的条目是 W8 在 2026-09-21 的真容器/真进程上跑出来的，不是从代码推的。

## 0. 十五秒定位表

| 症状 | 先看这里 |
|---|---|
| 小程序/管理端全线 401，但令牌没过期 | §1.1（八成是 426 或闸门，不是鉴权） |
| 详情/投影全线 503 | §1.2 `feige.v2.cache.enabled=false` 是**设计**，不是故障 |
| 充值下单返回 503 `CAPABILITY_NOT_CONFIGURED` | §1.3 渠道能力未接线，`durable_job` 停在 RETRY |
| 事件"发出去了但没人收到" | §1.4 先看 `EVENTS_TRANSPORT` 是不是 `memory` |
| 事件消费了却没进索引 | §2.4（死信**有**告警 `V2DlqNotEmpty`；先确认 `feige.v2.search.dlq` 里有没有原件，再面对"为什么"——那要日志）|
| 改了 `spring.rabbitmq.listener.simple.prefetch/concurrency` 但 broker 侧读数没变 | §2.4（这两项自台账 §58 起有消费方；判据是 `rabbitmqctl list_consumers`，不是 Java 侧。`acknowledge-mode` **仍然不是开关**，生效点在 `V2EventConsumerConfiguration:104`）|
| 副本重启后 outbox 里的行不动了 | §1.5 租约与 worker-id |
| 管理端写操作 403 `AUTH_MFA_REQUIRED` | §1.6 那个管理员没绑 TOTP，与策略/DB/网络无关 |
| 学生认证提交恒 503、审核队列永远空 | §1.7 对象存储未接，自助认证在现网**本就不可用** |
| 需要以管理员身份跑一次操作/测试，但没地方登录 | §1.8 V2 没有管理员登录入口，只能升 `tenant_membership` |
| 后台任务把某条动作"吞了"，日志里没有 | §2.1 孤儿 `durable_job` |
| `mvn` 报"找不到符号/程序包不存在"，源码明明在 | §3.1 共用 `~/.m2` 的构件混用 |
| 测试"跳过了但 CI 是绿的" | §3.2 docker 没起时 Testcontainers 全跳 |
| 备份跑完没报错，恢复时才发现是空的 | §4.1 本轮 P0，已修，判据在清单里 |

## 1. 请求进得来吗（网关链，不是业务链）

### 1.1 426 伪装成 401

V2 的闸门链是 `V2GatewayGateFilter`（客户端版本）→ `V2AuthenticationFilter`（鉴权）→ 业务。
**版本闸门在鉴权之前**：低于 `feige.v2.release.minimum-client-version`（默认 `2.0.0`）的请求
直接 `426 CLIENT_UPGRADE_REQUIRED`，跟令牌无关。

一步确认：看响应体的 `code` 是不是 `CLIENT_UPGRADE_REQUIRED`、状态码是不是 426；
再确认请求头带了 `X-Client-Version`。缺这个头的新客户端会**全部**被挡，症状是"全线 426"而不是"部分 401"。
另一条同源症状：写冻结时 `403/503 + WRITE_FROZEN`，也不要按鉴权查。

### 1.2 缓存是拒绝式的，关掉就是 503

`feige.v2.cache.enabled` 缺省 `false`，此时详情/投影走**拒绝式实现 → 503**，
而不是"零缓存全量穿透 MySQL"。这是刻意选择：宁可显式失败，也不要在故障时把数据库打穿。
所以"503 但 MySQL 很闲"是预期行为，处置是开缓存或改代码，**不是**扩容 MySQL。

真缓存生效的判据（E2E 已钉住）：读一次详情后，Redis 里应出现
`v2:content:{tenant}:{policyVersion}:{viewerClass}:detail:{id}`；
`policyVersion` 或 `viewerClass` 变了 key 就变——**权限策略发布后没有立即生效**，先查是不是旧 key 还在被命中。

### 1.3 资金渠道：诚实的 503 比假的 201 好

微信支付未配置（`feige.v2.payment.wechat.enabled=false` 或五项缺一）时，下单是显式失败，
`durable_job` 落 `state=RETRY`、`last_error` 含 `CAPABILITY_NOT_CONFIGURED`，
同时**关单任务仍留在 READY**（不会把没成功的单子当已履约关掉）。
E2E 里 `V2MoneyE2EIT` 就是钉这几条事实的。查现场：

```sql
SELECT kind, state, COUNT(*) FROM durable_job GROUP BY kind, state;
SELECT business_key, state, last_error FROM durable_job WHERE state <> 'DONE' ORDER BY id DESC LIMIT 20;
```

`business_key` 的形态是 `CHANNEL_CREATE_PAYMENT:<paymentId>` / `CLOSE_EXPIRED_PAYMENT:<paymentId>`，
用它可以直接把任务对回业务单据。

### 1.4 `EVENTS_TRANSPORT` 的默认值是给单机的

缺省 `memory`：投递即成功、**重启即丢**。本地跑没事，多副本一定出事（副本 A 发的事件副本 B 看不见）。
多副本/生产必须 `EVENTS_TRANSPORT=rabbit`。判据：装配期是否声明了真实容器（E2E 的
`V2EventBackedE2EIT` 里那条被 `@Disabled` 的消费循环就是这个坑的取证点）。

### 1.5 outbox / job 的租约

`feige.v2.events.outbox.lease=30s`、`jobs.lease=60s`、`poll-interval` 分别 500ms / 1s。
`worker-id` 留空时启动期随机生成——**这意味着同一副本重启会换署名**，租约要等旧署名过期才接管。
多副本部署务必显式注入 `V2_OUTBOX_WORKER_ID` / `V2_JOB_WORKER_ID` 且逐副本互异，
否则表现为"发布后事件延迟 30s 才出去"，看起来像 broker 慢。

### 1.6 管理员高风险动作：没绑二次因子就是 403，绑了但口令错是 401

`HighRiskAction` 里已接线的六个动作（改学校访问策略、审认证、撤销认证、封禁/解封、
撤销他人会话、授予角色）在业务写之前一律过 `AdminMfaService#requireSecondFactor`。
两条实测出来的语义差别（`V2VerifiedAuthorE2EIT` 钉住）：

| 现场 | 返回 | 说明 |
|---|---|---|
| 管理员从未绑定 MFA | `403 AUTH_MFA_REQUIRED` | 不是"降级放行"，也不留下任何写入（策略版本不推进） |
| 已绑定但 `otpCode` 不在 ±1 时间步窗口内 | `401 AUTH_MFA_INVALID` | 语义上是"这一跳的凭证不对"。共享请求层的 `canRetryOn401` 对写请求一律不重试，所以不会把敲错口令变成静默重放；代价只是客户端白刷一次令牌 |
| 同一个时间步的码提交两次 | 第二次 `AUTH_MFA_INVALID` | 重放保护按时间步 CAS 记账（`TotpOtpAdapter#verify`） |

**运维口径**：管理端报 `AUTH_MFA_REQUIRED` 时不要去看策略、数据库或网络——那个管理员账号
就是没绑 TOTP。绑定流程是 `POST /api/v2/auth/mfa/enroll`（拿 `provisioningUri`，里面是
Base32 密钥，SHA1/6 位/30 秒）→  authenticator 出码 → `POST /api/v2/auth/mfa/verify`。
`HighRiskAction.FORCED_REFUND` 目前**只有枚举没有调用点**（强制退款路由还没建）；
接那条路由的人必须同时把 `requireSecondFactor` 接上，否则它成为第一个不过二次因子的强资金动作。

### 1.7 自助学生认证在 HTTP 面上到不了 `VERIFIED`（未接对象存储）

装配里 `VerificationEvidencePort` 的唯一实现是 `UnconfiguredVerificationEvidenceAdapter`
（每条方法抛 `CAPABILITY_NOT_CONFIGURED`→503），而控制器只放行 `STUDENT_CARD` 与
`ENROLLMENT_PROOF` 两种方式，它们都 `requiresUploadedEvidence()`。所以：

- `POST /api/v2/verifications` 在任何已部署 profile 上恒 503，不是"偶尔失败"；
- 没有 `PENDING` 记录 → `/api/v2/admin/verifications` 审核队列恒空 → 没有账号能成为 `VERIFIED`；
- 依赖认证态的产品开关（`VERIFIED_ONLY` / `VERIFIED_SAME_SCHOOL` 策略）在现网等价于关闭。

要开放自助认证，缺的不是配置项而是一个真实适配器（`@Primary` 覆盖那个 Bean）+ 桶与 ACL。
E2E 台架为了让这条链路有真进程证据，自带了一个内存对象存储替身
（`V2E2EObjectStorageDouble`，只替这一次外部调用），而 `V2EvidencePortFailClosedTest`
钉住"线上装配仍是拒绝式"——两条一起看才不会读成"认证功能可用"。

**还有一条会让人排查半天的推导关系**（E2E 实测，`V2VerifiedAuthorE2EIT` 第三条用例）：
`student_verification_enabled` 不是一个独立开关，它**由 mode 推导**——
控制器写的是 `body.mode() != OFF`。所以"mode=OFF 但开启学生认证"这种组合在 API 上不存在，
mode 一旦设成 OFF，该校连 `POST /api/v2/verifications` 都会 409 `STUDENT_VERIFICATION_DISABLED`。
运营上要"先收认证、暂时不设阅读门槛"是做不到 的：要么给一个非 OFF 的 mode，要么整条认证链关闭。

**契约里三个字段是惰性的**（登记，不改口径；证据 `V2AdminVerificationController.java:189-190` +
`packages/api-contract/openapi.yaml:3363-3372`）：`SchoolAccessPolicyUpdateRequest` 声明的
`anonymousPublishAllowed`、`externalViewerAllowed` 服务端收下后无人读取，
`expectedVersion` 被契约标成 **required** 但 `changePolicy` 是从库里回读版本再 CAS，
客户端传什么都不参与判定。响应侧 `SchoolAccessPolicy` 同样声明了那两个字段（且
`additionalProperties: false`），而 `AccessPolicyView` 里根本没有它们——**永远不会下发**。
这是契约漂移的一种新形状："声明了但两边都不动"，`check-contract-sync` 目前抓不到。

### 1.8 管理端身份从哪来（V2 目前没有管理员登录入口）

角色不是 JWT claim 说了算：`TenantApplicationService#authenticate` 每次请求回读
`tenant_membership`。V2 既没有管理员登录接口，迁移里也没有管理员种子行（只有 DDL），
所以运维/台架拿到管理端身份的唯一做法是：注册普通账号 → 把那一行关系升成
`SCHOOL_ADMIN` → 正常登录。E2E 里固化成 `V2EndToEndFixture#registerAndLoginAdmin`。
注意别用 `PLATFORM_ADMIN`：`MembershipSelection#select` 会过滤 platform-wide 关系，
登录后拿不到上下文。

## 2. 事实链自查（钱、事件、幂等）

### 2.1 孤儿 durable_job

`durable_job` 里有 `CHANNEL_CREATE_PAYMENT` 而 `payment` 表里没有对应单据，是**装配缺口的直接信号**：
任务表与业务表之间没有外键约束保护这种不一致。发现即登记，不要手工删任务——删了就等于把缺口抹平到看不见。

### 2.2 幂等键的复用是 409，不是 500

同 `Idempotency-Key` 同参数 → 重放首个结果（同一个 `paymentId`，库里仍只有一行）；
同 key 不同参数 → `409 IDEMPOTENT_KEY_REUSED`；不带 key → `400`。
这三条都在 `V2MoneyE2EIT` 里。线上如果看到大面积 409，**是客户端复用了键**，不是服务端故障。

竞态的另一面：幂等预留用 `SELECT … FOR UPDATE`，InnoDB 在并发下会给 gap lock 死锁。
实测 100 并发同键会出现 `{201: 6, 500: 94}` 的分布（`V2ConcurrencyGuardIT` 里那条被 `@Disabled` 的可用性用例），
这是**已登记 P0**，不是偶发。

### 2.3 隔离级别不要"顺手改严"

Hikari 显式钉 `TRANSACTION_READ_COMMITTED`。改回 MySQL 默认的 `REPEATABLE READ` 之后，
幂等重放分支读不到并发动作刚提交的行，会把已存在的单据报成 404（实测于同键并发用例）。
谁提"生产应该用更严格的隔离级别"，请把这条一起回答。

### 2.4 死信与重放

- 死信落两处：broker 的 `feige.v2.*.dlq`（拓扑在 `docker-v2/rabbitmq/definitions.json`）
  与库里的 `dead_letter_event`（业务侧不可重试失败）。**只查一处会漏**——而且这两处**会分手**，
  不是"迟早都对上"：quorum 队列带 `x-delivery-limit`，到数后是 **broker** 把原件投进 DLQ 的，
  消费者那一侧从没返回过 `DEAD` ⇒ 表里零行。真进程里已量到实例（卡片 W8-E2E-P0-8，
  `audit-evidence/w8/index-upsert-dead-letter-2026-09-21.txt` §F）。此时
  ①只有 broker 侧指标 `V2DlqNotEmpty` 会响（读表的两条静默）；
  ②`DeadLetterReplayService` 按表里的 `deadLetterId` 进，**这类原件重放不回来**，
  只能人工按 event-id 去 DLQ 捞——所以 DLQ 报警的处置单里"查一眼 dead_letter_event"必须写"两边各查一次，
  单边为空不代表另一侧干净"。
- **一条死信只进它自己那条 DLQ**（台账 §66 修复后的口径）。`feige.v2.dlx` 出厂时是 `fanout` 且 8 条
  绑定的路由键全为空串——fanout 无条件忽略路由键并投给每一条绑定，本轮在隔离节点实测
  **1 条死信 → 8 条 DLQ 各 1 份副本**。修前的三份代价都归运维：①`V2DlqNotEmpty` 按
  `feige\.v2\..*\.dlq` 正则逐队列判，同一次死信会叫醒 8 次；②资金/交易事件的原件同时躺在
  搜索、统计等 7 条与它无关的队列里，而 `DeadLetterReplayService` 只扫自己那条 ⇒ 其余 7 份
  没有任何代码路径会清，DLQ 只增不减；③按队列名排查会误导——在 `search.dlq` 里看到的原件
  未必来自 search 分类。现在 `feige.v2.dlx` 是 `direct`、每条 DLQ 的绑定键就是它自己的队列名，
  两侧由 `EventKind.Category.deadLetterQueueName()` 单点命名，并由 `V2DeadLetterTopologyTest`
  （结构）+ `V2EventBackedE2EIT#eachDeadLetterLandsInExactlyItsOwnQueue`（真容器 1:1 读数）常驻守着。
  ⚠️ 但**这条修复不会靠"重新导入 definitions"自动生效**：交换机类型不可原地变更，导入只追加绑定，
  整个过程的日志是 0 条 error 而节点仍是 fanout（实测），删除与核对口径见 `docker-v2/README.md` §6/§6.1。
- **死信有告警，缺的是成因**：`V2DlqNotEmpty`（`docker-v2/monitoring/rules/v2-alerts.yml:132`，critical、`for: 1m`）按队列名正则覆盖**全部** `feige.v2.*.dlq`（不只是资金那条 `V2DeadLetterOpen`），指标来自 rabbitmq 的 prometheus 插件（`prometheus.yml:28` 的 `feige-v2-rabbitmq`）。真进程里已量到过实例——W8 的畸形报文用例（`V2EventBackedE2EIT`）在认领自己那条之前，`feige.v2.search.dlq` 里就排着**真实事件**的原件（本轮 foreign=1）：这会叫醒人，但叫完之后为什么死信只能靠日志猜，因为 `inbox_event.result_summary` 只存异常类名（台账 §50.5-3）。切换窗口内除了看告警，还要按发布检查清单 §8 的日志哨兵查一次
  `unknown delivery tag`（该类盲区目前唯一可复核的替代判据；W8 全量套件的两次读数：
  `cf4700c9` 之前的 HEAD=`c65fe29c` 是 6 条，之后的 `7d9155b3` 是 0 条）。
- 重放要有授权事实：`event_replay_request`。人工把 DLQ 里的钱类消息直接推回业务队列是禁止动作。
- ⚠️ **手动 ACK 的真相在代码里，不在这两行 yml 上**：`V2EventConsumerConfiguration:104`
  （`eventConsumerContainers` 里的 `container.setAcknowledgeMode(MANUAL)`）才是生效的那一处——
  这一项**不是可调项**：把 yml 的 `acknowledge-mode` 改成 `auto` 也没用，代码会按
  `RabbitAckProtocol`（监听器自己 ack/nack）再钉一次 MANUAL。钉它的代价是没有别的写法：
  AUTO 下容器会在 listener 返回后再 ack 一次，broker 以 406 `unknown delivery tag` 关通道（台账 §50.3）。
- ✅ **`prefetch` / `concurrency` / `max-concurrency` 从台账 §58 起是真开关**：消费容器由 Spring Boot
  自动装配的 `rabbitListenerContainerFactory` 造（`eventConsumerContainers` 的第一行），
  所以这三行 yml 有了消费方。此前（≤`75a9b38e`）容器是 `new SimpleMessageListenerContainer(cf)` 手搓的，
  那类构造器不读 Boot 配置，于是"改了 yml 运行时不动"，预取实际停在 250、并发停在 1。
  **可复核判据在 broker 侧**，不在 Java 侧（Spring AMQP 对这两项没有 public getter）：
  ```
  docker exec feige-v2-rabbitmq rabbitmqctl list_consumers -p / queue_name prefetch_count --no-table-headers
  ```
  每条已登记队列应出现 `concurrency` 行、每行 prefetch 等于 yml 的值；出现 250 就是容器又被手搓了。
  常驻哨兵：`V2EventBackedE2EIT#listenerConsumersCarryConfiguredPrefetchAndConcurrency`（真 broker 读数），
  结构侧配套 `V2EventConsumerConfigurationTest`（工厂口径落地 + AUTO 也必须改回 MANUAL）。
  ⚠️ 并发生效意味着同一队列上可能同时有多颗消费者：幂等由 Inbox（`insertIfAbsent` + attempts CAS）承担。
  拓扑里声明了 `x-single-active-consumer=true` 的只有 **money / trade / job** 三条
  （`definitions.json` 现扫，notify·search·cache·stats·ai 五条没有）——那三条一次仍只有一颗在消费，
  多出来那颗是热备，由 broker 负责而不是由容器写死并发负责。
  要全局退回"一队列一消费者"就把 `RABBIT_CONCURRENCY` 配成 1；
  反过来要**改队列参数本身**（含 SAC）才需要维护窗口删队列重建，见 §4.5。

## 3. 构建与门禁（这台机器上会反复咬人的几件事）

### 3.1 共用 `~/.m2` 造成的"找不到符号"

所有并行会话共用本机 Maven 仓库。**别人 `install` 一次，你单模块构建拿到的就是他们工作树的半成品**，
典型报错是 `NoClassDefFoundError: com/feige/v2/platform/port/RateLimitDecision` 或"程序包不存在"。
处置顺序：

```bash
cd server-v2
mvn -o install -Dmaven.test.skip=true -pl feige-bootstrap -am   # 把上游钉回你的源码
mvn -o -Pintegration test -pl feige-bootstrap -Dtest=V2*E2EIT
```
判据：钉完再跑就好了 → 是构件混用，不是代码问题。

更狠的一种同源故障（本轮实测）：**别人 install 的正此刻写到一半**，
你的 JVM 读那个 jar 会拿到
`java.util.zip.ZipException: ZipFile invalid LOC header (bad signature)`，
而它**不报在构建期，而是报在测试期**：Spring 侧表现为
`Failed to load ApplicationContext`，再往上一层被我的台架翻译成
"注册失败 13902967871: 401 {}"。看着像鉴权炸了，其实是磁盘上的半截 zip。
三条自查顺序（都只要几十秒，能省掉半天）：

1. `ls -l ~/.m2/repository/com/feige/v2/*/2.0.0/*.jar` 看 mtime 是否晚于你这次构建开始时间；
2. `for j in ~/.m2/repository/com/feige/v2/*/2.0.0/*.jar; do unzip -tqq "$j" || echo BAD $j; done`；
   全都完好而你的进程仍报错 → 就是读取窗口撞上写入，重跑即可；
3. `netstat -ano | grep 8092` 与 `tasklist | grep java.exe`：本机可能同时有**别人的 V2 实例在跑**
   （本轮实测 8092 与 6379 都被占），这时任何"端口不对/拿到奇怪响应"的猜测都优先怀疑共用主机。

**取门禁证据请在独立 worktree 里跑**（`git worktree add --detach <路径> <commit>`），
只同步自己那三个用例目录，别人的测试源码保持该 commit 的版本——
否则会把别人未提交的在途测试（他们依赖尚未提交的主代码）算成你的红。
本轮就是这么把"管理端 `AdminReadModelIT` 编译不过"从自己的账上摘出去的。

### 3.2 `-am` 会被别人的测试源码拖住

`-am` 的 reactor 会连上游模块的 **testCompile** 一起做。HEAD 上任何一处别人未跟改的测试源码
（本轮是 `V2AiControllerTest:74`）都会让下游所有人的门禁跑不到自己。
`scripts/v2/run-e2e-suite.mjs` 固化了"先 install 跳测试编译、再单模块跑"的取证据顺序，
**但这是取证据的办法，不是放行理由**——全 reactor 红仍然是发布阻断项。

### 3.3 SKIP 不是 PASS（本轮踩过两次）

- 台架带 `@Testcontainers(disabledWithoutDocker = true)`：docker 守护进程没起 → 整套 E2E **全部跳过**
  → `mvn` 仍然 BUILD SUCCESS。
- `-Dtest=<模式>` 打错字 → surefire 默认"没匹配到"也不算失败。

用 `node scripts/v2/run-e2e-suite.mjs` 跑，它解析 surefire XML 并要求
"报告是本轮新写的 + failures=0 + errors=0 + skipped 必须用 `--expected-skips=<n> --skip-reason=<台账出处>` 显式申报"。
申报数与实测数不等就红——多加一条 `@Disabled` 或者悄悄摘掉一条，都会被发现。

### 3.4 中文断言消息与 GBK

本机 shell 输出是 GBK，Maven/中文断言消息直接看是乱码，要 `iconv -f GBK -t UTF-8`。
**测试源码里的字符串字面量保持 ASCII**：非 ASCII 字面量在编译期没问题，
但在报告/日志/比对里全是坑（本项目已因此踩过两次）。程序判据一律走 XML 或退出码，不解析中文日志。

### 3.5 `.sh` 在 Windows 工作树里是 CRLF，进不了 Linux 容器

仓库以 LF 存储，但本机 `core.autocrlf=true` → 工作树里 `.sh` 是 CRLF。
`docker cp` 进容器再 `sh` 执行，第一行 `set -eu\r` 就 `invalid option`，脚本压根没跑起来。
两条正解，任选其一，别混用：
- 灌进容器时剥 CR：`tr -d '\r' < scripts/v2/backup-v2.sh | docker exec -i C sh -c 'cat > /tmp/x.sh'`（演练脚本就是这么做的）；
- 或者给仓库加 `.gitattributes`（`*.sh text eol=lf`）——**仓库根文件，需单独批准**，见台账登记。

顺带：`docker exec` 的参数在 Git Bash 下会被 MSYS 路径转换，`/tmp/x.sh` 会变成 `C:/Users/.../Temp/x.sh`。
调用侧设 `MSYS_NO_PATHCONV=1`（演练脚本改用 Node 起进程，天然绕开）。

## 4. 备份与恢复

完整可执行版本见 [V2-RECOVERY-DRILL.md](./V2-RECOVERY-DRILL.md)（`node scripts/v2/recovery-drill.mjs`），
这一节只放"为什么这么规定"。

### 4.1 备份必须自己作证（本轮 P0）

`scripts/v2/backup-v2.sh` 曾经产出 **20 字节的空 gzip**，走完 sha256 + manifest 全流程，
只因未配对象存储才退 3——也就是说"看起来备份成功了"。两个根因：

1. `--defaults-extra-file` 必须是命令行**第一个**选项，放在 `-h/-P/-u` 之后 MySQL 客户端直接报
   `unknown variable`，mysqldump 立刻失败；
2. `mysqldump … | gzip` 的管道退出码取的是 gzip 的，导出失败被吞。

现在的判据（`recovery-drill.mjs` 里有变异检验，用不存在的库名诱导失败必须退 4）：
产物字节数、dump 内 `CREATE TABLE` 条数 = 库内基表数（本轮 110=110）、`-- Dump completed` 收尾标记、
`gzip -t` 解压自检。**任何一条不成立就不出备份**，而不是出一个完整的假备份。

### 4.2 PITR 锚点只能来自 dump 自己

实测 MySQL 8.4 的 mysqldump 在 `--source-data=2` 下**不再输出 `CHANGE MASTER` 行**（有无 `--single-transaction` 都一样）。
现在用 `--set-gtid-purged=AUTO`，把 dump 一致性快照对应的 GTID 集写进 `pitr_gtid_purged=`。
用"导出前记录的位点"重放会把全量已含的事务再算一遍，恢复必然撞主键——这类做法现在脚本里直接拒绝。

另两条实测事实：
- 恢复实例导入后 `gtid_executed` 是**两个 server uuid 的并集**（源实例的 + 恢复实例自己的），
  判据只能问"锚点是否被覆盖"（`GTID_SUBSET`），问"是否等于锚点"会把正常读成故障；
- 多行 `INSERT INTO … VALUES (…),(…),(…)` 在 autocommit 下是**一个事务一个 GTID**。
  想按"笔数"估恢复点，会估错。

### 4.3 官方 `mysql:8.4` 镜像里没有 `mysqlbinlog`

实测 `command not found`。所以"mysqlbinlog 文件流 | mysql"这种教科书式 PITR 在容器里**执行不了**。
恢复实例的增量段走 GTID 复制：`CHANGE REPLICATION SOURCE TO … SOURCE_AUTO_POSITION=1`
+ `START REPLICA UNTIL SQL_AFTER_GTIDS='<事故前一刻>'`。
真要在宿主机上用 mysqlbinlog，需要额外装客户端工具包，别假设容器里有。

顺带两个复制现场的坑（都是本轮实测）：
- 恢复实例与源实例 **`server-id` 必须互异**，否则 IO 线程直接停在
  `Last_IO_Error: … source and replica have equal MySQL server ids`，而 SQL 线程显示 Yes，很迷惑；
- GTID 复制对"已应用的事务"天然幂等，但对**事故本身**毫不设防：不加 `UNTIL` 追到最新，
  那条误删会被原样重放（演练里 8 行 → 0 行）。"恢复到最新" ≠ "恢复到正确时刻"。

### 4.4 Redis 的恢复依据是 AOF，不是快照

`docker-v2/redis/redis.conf`：`appendonly yes`、`appendfsync everysec`、**`save ""`**、
`rename-command FLUSHALL ""`（`FLUSHDB`/`DEBUG` 同样禁用）。含义：

- **永远不会产出 `dump.rdb`**（实测数据目录里没有它）→ 任何"恢复 dump.rdb"的通用手册指令对 V2 无效；
- 运维**无法手工清空缓存**（`FLUSHALL` 报 unknown command）→ 冷启动只能靠丢卷重建，
  这是刻意的：把"清缓存"变成一次有计划的运维动作而不是随手一条命令；
- 设计语义写在配置头部：Redis 只承载缓存/限流热桶/WS 路由，**所有 key 必须可重建**，
  AOF 只是"重启少打一次 DB"的优化，不是恢复依据（见 `docs/architecture-v2/RPO-RTO.md` 第 3 节）。
  所以 Redis 全丢的正确处置不是"抢救数据"，而是确认冷启动降级路径成立（§1.2 的 503 与 §6 的限流兜底）。

### 4.5 RabbitMQ：拓扑回来了不等于能用

`docker-v2/rabbitmq/definitions.json` 是队列/交换机/绑定的**唯一事实源**，
但它只有 `vhosts / exchanges / queues / bindings` 四段——**没有 `users`，也没有 `permissions`**（实测）。
所以从事实源重建出来的新节点上应用账号不存在，应用首连一律 `ACCESS_REFUSED`，
而 16 条队列看着一切正常。恢复流程必须显式两步：

```bash
rabbitmqctl add_user "$RABBIT_USER" "$RABBITMQ_PASSWORD"
rabbitmqctl set_user_tags "$RABBIT_USER" administrator
rabbitmqctl set_permissions -p / "$RABBIT_USER" ".*" ".*" ".*"
```
（`docker-v2/docker-compose.yml` 里的 `RABBITMQ_DEFAULT_USER/PASS` 只在**首次建库**时生效，
对"从 definitions 重建"这条路径不起作用——归因未做满之前不要写成"definitions 会删用户"。）

其余实测约束：
- 队列参数（`x-queue-type` / `x-single-active-consumer` / `x-delivery-limit` / DLX）**不可原地变更**，
  改任一参数都要维护窗口删队列重建，否则 `PRECONDITION_FAILED - inequivalent arg`；
- `money / trade / job` 三条队列带 SAC：**禁止 `basic.get`**，
  实测返回 `405 RESOURCE_LOCKED - basic.get operations are not supported by quorum queues with single active consumer`。
  想"手工捞一条看看"只能对不带 SAC 的队列（`notify/search/cache/stats/ai`）做，或起真消费者；
- quorum 队列的深度是 raft 提交后**最终一致**，投完立刻读会看到 0（实测会把成功判成失败）；
- `rabbitmqctl` / `rabbitmqadmin` 的正常输出走 **stderr**。用 `2>/dev/null` 取它们会得到空，
  看起来像"没有队列"；
- 每条队列还有一条指向默认交换机的隐式绑定，`list_bindings` 把它打印成以 TAB 开头的行。
  按行数判断绑定是否齐会数出 32（= 声明 16 + 隐式 16）——要按三元组集合比。

## 5. 数据与租户边界

- 多租户收窄在仓储层，不在 Controller：漏一处就是跨校读。E2E 的越权矩阵（`V2SecurityE2EIT`）
  覆盖跨租户读（**真 PUBLISHED** 内容，批准过的）、跨租户写、平台级路由、匿名与伪造令牌、
  会话劫持五类；读的那条同时断言信息流里不出现该内容的 ID。
- 平台级读要显式授权事实：`account_tenant_membership` 缺记录时切租户被拒，
  **不要**为了让测试通过而把校验注成通过（本轮 E2E 是插入真实 membership 事实来测正向路径的）。
- `account.phone_hmac_index` 是**死列**（无写入点）而管理端投影在读它。这类"列在、值永远是空"的
  形状，加日志/索引都不如先看写入点：判据 `grep -rn "phone_hmac_index" server-v2 --include=*.java`。

## 6. 限流

- `feige.v2.ratelimit.enabled=true` 只是机制总开关；`rules: []` 时**不过滤任何路径**。
  档位目录在 `RateLimitPolicy`（`login=5/min` 等），配错 scope 会在首个请求上显式报错（好事）。
- 桶按**调用方**归集，不是按账号：`login` 档位的桶打满会把同一来源的其它登录一起饿死
  （实测：给共用上下文配了规则，隔壁用例的登录被限死）。给限流单独一套上下文/用例。
- 不配 `TRUSTED_PROXY_PREFIXES` **不会**改变应用的地址采信（更正 2026-10-10：应用里没有读这个键的代码，
  `application.yml` 的同名键已删）。今天采信 XFF 的是 `server.forward-headers-strategy: framework` 注册的
  `ForwardedHeaderFilter`，它取 `X-Forwarded-For` 最左项且**没有可信代理白名单**。所以症状相反：
  客户端自己塞一个 XFF 就能换匿名桶 key（见第 7 节"可信代理"那行），而不是"全站一起被限"。
  边缘（nginx `set_real_ip_from` / ingress-nginx 全局配置）覆写该头是目前唯一的护栏。
- Redis 不可用时降级到 `rate_limit_bucket` 持久桶而不是放开。所以 `hikaricp_connections_pending` 异常升高时
  要同时看 `feige_v2_rate_limit_rejected_total{scope}`——两者一起涨说明是降级而不是数据库慢。
  （配置里 `backend: redis` 是**预留**：Redis 热路径尚未接线，当前唯一存储就是那张表。）

## 7. 交付面的已知缺口（登记，不是待办清单）

| 缺口 | 现状 | 影响 |
|---|---|---|
| CSP 未下发 | 响应头有 `nosniff` / `X-Frame-Options: DENY` / `Cache-Control: no-store`，**没有** `Content-Security-Policy`（实测，E2E 显式断言其不存在并留卡） | 交付面只出 JSON，不是活的执行点；纵深防御少一层 |
| 回调 IP 白名单 | V1 的 `PaymentCallbackIpFilter` 未迁入 V2，prod 里也没有对应实现 | 回调把关只有平台证书验签；"prod 不配就阻断启动"是假事实 |
| 事件消费闭环 | ①**已修**：`eventListenerContainers` 那组监听容器改成了 SmartLifecycle 壳（`99f9ae00`，W3），此前返 `List<…>` 不是 Lifecycle Bean，容器从未 start；②**已不再是空档**：全仓现扫没有 `eventConsumerRegistry` 这个 Bean，登记制是 `V2EventBusinessHandlerConfiguration:70-99` 里那 9 条（notify / trade×4 / search×4 / stats）——真进程读数能证明 handler 真在跑（`inbox_event.consumer_group=feige.v2.search.queue` 且 `result_summary` 是 handler 抛出的异常类名） | 卡片 W8-E2E-P0-2 的第①层已随修复摘除；第②层这句话本身过期了，照它排查会以为死信是"没接处理器"（台账 §56.5-1） |
| ~~评论正文 AAD 两侧不一致~~ | **已修**（`76f4ac64`，W3）：读取方 `JooqCommentThreadQueryAdapter#bodyAad` 委托唯一写入方 `JooqCommentRepository#bodyAad`，同一列密文收敛成一个 AAD 出口 | 原卡片 W8-E2E-P0-4，现为常驻绿用例 `detailWithCommentsReadsBackThroughOneAadOutlet`。**变异实证**：把读取方 AAD 换成任意另一套字面量，该用例即在详情读上拿到 500 `INTERNAL_ERROR`（同轮其余 8 例仍绿）——这条判据真的咬在 AAD 一致性上 |
| 同键并发的错误分类 | 100 路同一把 `Idempotency-Key` 充值 `{201=13, 500=87}`，异常是 MySQL 1213 死锁 | 资金不变量没坏（恰好一张单），坏在把可重试条件报成 500；卡片 W8-E2E-P0-3（归 W2 主代码） |
| 无 ES 默认形态下每次发布都死信 | `SearchIndexMirrorHandler` 四个入口里只有 `onIndexUpsert`（`:48`）漏了 `portReachable()` 守卫，而发射侧 `ContentApplicationService:449/:535` 不看 ES 在不在：`search.indexUpsert` 抛 `SearchUnavailableException` → 被判可重试 → nack(requeue=true)；但队列上的 `x-delivery-limit: 3` 会先一步把原件收进 `feige.v2.search.dlq`，**授权台账 `dead_letter_event` 因此一行都没有**（实测 attempts 停在 4、库里 0 行） | 卡片 W8-E2E-P0-8；复现用例已常驻（`@Disabled`），**修好删卡片即转绿**。证据 `audit-evidence/w8/index-upsert-dead-letter-2026-09-21.txt`（含三次跑读数）；归 W3/W5，主代码 W8 未动 |
| ~~通知 eventId 契约~~ | **已修**：跨用户点赞/关注的扇出现在能跑通，`notification` + `outbox_event` 各留一行，已转成常驻绿用例 | 原卡片 W8-E2E-P0-1；此前"403 未归因"是用例前提不成立（内容没批准，被状态闸门先拒） |
| ~~详情跨租户读泄漏正文~~ | **系误报**：真 PUBLISHED 内容被跨校读时返 200 + 固定占位（`accessGranted=false`、无 `body`、`authorId`/`handle` 置空），V2 的拒绝词汇本来不是 403/404 | 原卡片 W8-E2E-P0-5；判据已按真实词汇改写并保持绿 |
| 管理员二次因子的**配置开关**（2026-10-10 删 `feige.v2.security.require-mfa-for-admin`，默认段与 prod 段各一行） | 保护**在**、开关**不在**：`AdminMfaService#requireSecondFactor` 对高风险动作无条件过闸（未绑定 MFA → `AUTH_MFA_REQUIRED`，验证失败进 `principal_login_state` 持久锁定），但 `V2Secrets`（`prefix=feige.v2.security`）record 分量只有 `jwt`/`crypto`，那两行没有任何绑定目标 | 值班读 `application.yml` 会以为"prod 里 MFA 是可以关的"——实际关不掉，也开不了新档位。要做成可配置：`V2Secrets` 加分量 + 启动期校验（禁止 prod 关）+ 关掉时的审计发射，缺一律别加开关 |
| 可信代理与 XFF 采信（2026-10-10 删 `feige.v2.security.trusted-proxy-prefixes` 与 `server.tomcat.remoteip-header`×2） | 两个键都没有消费方。真实链路：`server.forward-headers-strategy: framework` ⇒ Boot 注册 `ForwardedHeaderFilter`（spring-web 7.0.9，该类**没有**可信代理白名单 setter），它取 `X-Forwarded-For` **最左项**且对任何对端生效；`V2RateLimitFilter#rawPrincipalOf` 的匿名桶 key 就是 `getRemoteAddr()`。旧键 `remoteip-header`（少一级 `.remoteip.`）不是属性 ⇒ 静默忽略；改成真键 `server.tomcat.remoteip.remote-ip-header` 反而会让 Tomcat 再装一个 `RemoteIpValve`（`TomcatWebServerFactoryCustomizer` 见该值有值就装，与 strategy 无关），两轮改写只增歧义 | **安全缺口，不是文档缺口**：能直连应用的客户端伪造 XFF 即可逐请求换限流桶（匿名限流形同可关；`rules: []` 默认不匹配任何路径这一点今天掩盖了它）。compose 形态的 nginx 用 `$proxy_add_x_forwarded_for` **追加**而非覆写，且 `set_real_ip_from 172.16.0.0/12` 覆盖 docker 网桥对端 ⇒ 边缘 `limit_req` 也按伪造值计。补法：边缘统一覆写 XFF（nginx 改 `$remote_addr` 或 ingress-nginx 配 `use-forwarded-headers` + 真实 IP 来源），或应用侧改成 `native` 策略并把三行配齐：`server.tomcat.remoteip.remote-ip-header: X-Forwarded-For` + `server.tomcat.remoteip.internal-proxies`（**对端**地址白名单，SB 4.1.1 元数据写明"逗号分隔的 CIDR 表或正则"，CIDR 由 Tomcat 自己匹配 ⇒ 别再手写 `startsWith` 比较）+ 需要穿透多层代理时才加 `trusted-proxies`（它管的是 XFF 链**内**的条目，挡不住直连伪造）。只改 `native` 不给 `internal-proxies` 是空读数：其默认值 `127.0.0.0/8` 不含 k8s 的 Pod CIDR（清单里写的是 `10.244.0.0/16`），`getRemoteAddr()` 仍停在 Pod IP，限流/审计/outbox 一起按 Pod 归集；`native` 与 `framework` 也不该同时生效，装了 RemoteIpValve 就别再留 `ForwardedHeaderFilter`。另：V2 没有任何读这些键的自研组件（`git log --all -S"RemoteIpCollector"` 零命中，该 class 在本仓任何 ref 都不存在），所以"把 `feige.v2.security.trusted-proxy-prefixes` 接出来"要么走上面这条纯属性路线（不需要 Java，但要 compose/k8s 把 `TRUSTED_PROXY_PREFIXES` 映射到 `SERVER_TOMCAT_REMOTEIP_*`），要么新增一个自研过滤器 + 自定义匹配语义——后者是拍板项，不是清扫项。`TRUSTED_PROXY_PREFIXES` 这个环境变量本身仍在 compose/k8s 里（`scripts/v2/verify-deploy.ps1` 的"生产可信代理范围"检查读它），摘除与否待拍板 |
| 登录侧 RSA 传输解密（2026-10-10 删 `feige.v2.security.jwt.rsa-private-key`） | V2 无 `rsaPrivateKey` 绑定、无解密路径；唯一 RSA 用途是微信商户私钥（另一个变量）。历史实证见 `docs/evidence/L8-exceptions-2026-09-21.md` X-14（非法值照样启动）。`RSA_PRIVATE_KEY` 仍留在 compose `:?` / ConfigMap / `verify-deploy.ps1` 的 prod 必填集里 | 口令等字段仍是明文过 TLS 边界（无应用层二次加密）；X-14 给的二选一（摘 `:?` 或补实现）仍未拍板，**别把 compose 里那一行当成"已启用"** |
| 平台级租户哨兵的可配性（2026-10-10 删 `feige.v2.tenant.platform-scope-tenant-id`，该段唯一键） | 哨兵是 Java 常量 `ActiveTenant.PLATFORM_SCOPE = 0L`，`feige.v2.tenant` 在 V2 没有任何 `@ConfigurationProperties` 绑定目标 | 行为没变（本来就不受这行影响），但"改这行就能换平台租户 ID"的读法是错的；真要可配，得把常量改成绑定值并同步所有以 `0` 硬编码比较处 |
| 链路追踪采样（2026-10-10 删 `management.tracing.sampling.probability`，连带 `TRACING_SAMPLE_RATE`） | SB 4.1.1 元数据没有任何 `management.tracing.*`，`server-v2` 全部 pom 里无 micrometer-tracing / brave / zipkin / opentelemetry 依赖 ⇒ 无 Bean 消费，"按 5% 采样"从未发生。当前 traceId 由 `TraceIdFilter` 自造（读 `X-Feige-Trace-Id` 或 W3C `traceparent`，否则生成），只在本进程内有效，不跨服务串链；nginx 发的 `X-Request-Id` 应用不读 | 跨副本/跨服务的调用串不起来，事故复盘只能按 traceId 逐段手工对（OBSERVABILITY.md 第 1 节那句"traceId 是唯一贯穿三者的键"目前只在单进程内成立）。补法：加 `micrometer-tracing-bridge-otel`（或 brave）+ exporter，再配采样；加依赖前这段别加回来 |
| jOOQ 日期时间读取选项（2026-10-10 删 `spring.jooq.write-sql-date-timestamp-to-local-date-time`） | SB 4.1.1 里 `spring.jooq` 只有 `config` / `sql-dialect`；main 源码无 `org.jooq.conf.Settings` 使用，V2 也无 codegen，DSLContext 由自动装配给出 ⇒ 该键从未生效 | 若哪天真的出现 `DATE` 列被读成时间戳形状的问题，落点是自定义 `DefaultConfiguration`/`Settings` Bean，不是 `application.yml`；先加复现用例再动 |
| `springdoc` 配置段（2026-10-10 整段删除，含 compose/ConfigMap/`.env.example` 的 `SPRINGDOC_ENABLED`） | V2 无 springdoc 依赖，`springdoc.api-docs.enabled` 没有绑定目标，所以"运行时文档端点被开关管着"是假的——端点从来不存在 | 无功能损失（不暴露运行时文档这一目标由"没有这个库"达成）。staging 清单里原本写的是 `"true"`，一并删掉，免得读者以为 staging 开着线上文档；契约唯一来源是 `packages/api-contract/openapi.yaml` |
| Jackson 日期键**改名**而非删除（`spring.jackson.datetime.*` → `spring.jackson.datatype.datetime.*`） | 旧键既不是属性也不是分组 ⇒ 静默忽略；ISO-8601 输出来自 Jackson 3 换了默认值（`DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS.enabledByDefault=false`，jackson-databind 3.1.5 实测）。旧注释把 2026-10-03 那次"旧 `serialization` 键启动即绑定失败"（那是枚举键 Map 的子项不认识 ⇒ 会响）错记成"`spring.jackson.datetime` 是已验证的修法"（那一条从来不响） | 已显式钉住，不再依赖上游默认值；同类"改默认值就静默变形状"的风险仍在契约里的其它时间字段上，判据是序列化端断言 ISO 字符串的用例（本次未新增测试，未改 Java） |

这几条都有编号卡片或绿用例兜着，**不要**在没读卡片前"顺手修一下"或把测试改绿。

## 8. 相关文档

- [V2-RELEASE-CHECKLIST.md](./V2-RELEASE-CHECKLIST.md) — 上线检查清单（门禁、开关、回滚判据）
- [V2-RECOVERY-DRILL.md](./V2-RECOVERY-DRILL.md) — 恢复演练：可执行脚本 + 本轮实测输出
- [../architecture-v2/OBSERVABILITY.md](../architecture-v2/OBSERVABILITY.md) — 指标与告警契约
- [../architecture-v2/RPO-RTO.md](../architecture-v2/RPO-RTO.md) — 恢复目标与依据
- [../architecture-v2/CONFIGURATION.md](../architecture-v2/CONFIGURATION.md) — 配置项事实源
- [../architecture-v2/PERFORMANCE-BASELINE.md](../architecture-v2/PERFORMANCE-BASELINE.md) — 性能基线与口径
- [RELEASE-AND-ROLLBACK.md](./RELEASE-AND-ROLLBACK.md) / [DATABASE-MIGRATIONS.md](./DATABASE-MIGRATIONS.md) — 旧应用历史归档，不适用于 V2
