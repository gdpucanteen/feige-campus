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
| 改了 `spring.rabbitmq.listener.simple.prefetch/concurrency` 但 broker 侧读数没变 | §2.4（这两项自台账 §58 起有消费方；判据是 `rabbitmqctl list_consumers`，不是 Java 侧。`acknowledge-mode` **仍然不是开关**，生效点在 `V2EventConsumerConfiguration:125`）|
| 副本重启后 outbox 里的行不动了 | §1.5 租约与 worker-id |
| 管理端写操作 403 `AUTH_MFA_REQUIRED` | §1.6 那个管理员没绑 TOTP，与策略/DB/网络无关 |
| 登录 400 `AUTH_CAPTCHA_INVALID` | 图形验证码错了或已作废（**答对答错都一次性**，答错必须重新拉图）。生产报这个就是用户输错；若台架报，查 `feige.v2.identity.captcha-required` 是否误开 |
| 忘记密码 409 `AUTH_SECURITY_QUESTION_REQUIRED` | 该账号没登记密保，自助通道对它**设计上不可用**——引导走管理员代重置（`POST /admin/users#RESET_CREDENTIAL`），不是故障 |
| 忘记密码 401 `AUTH_RESET_CHALLENGE_INVALID` | 挑战过期（15 分钟）或答案连错 5 次作废——重新发起即可，不是故障 |
| 管理端接口 403 `ACCESS_DENIED` 且 audit 有 `identity.permission.denied` | V72 细粒度权限拒绝：该账号的自定义角色/内置角色不含此功能键。给权限 = 在「角色与权限」改角色键集或在用户管理重新指派，服务端 ≤30s 生效 |
| 权限/角色改了但有的管理员还是旧菜单 | 前端菜单在刷新页面后更新、服务端缓存 ≤30s——先确认是否真的等过这两个窗口，再查是否指派/停用操作没落库 |
| 学生认证提交恒 503、审核队列永远空 | §1.7 对象存储未接，自助认证在现网**本就不可用** |
| 需要以管理员身份跑一次操作/测试，但没地方登录 | §1.8 V2 没有管理员登录入口，只能升 `tenant_membership` |
| 后台任务把某条动作"吞了"，日志里没有 | §2.1 孤儿 `durable_job` |
| `mvn` 报"找不到符号/程序包不存在"，源码明明在 | §3.1 共用 `~/.m2` 的构件混用 |
| 测试"跳过了但 CI 是绿的" | §3.2 docker 没起时 Testcontainers 全跳 |
| 备份跑完没报错，恢复时才发现是空的 | §4.1 本轮 P0，已修，判据在清单里 |
| 概况页「集群」格显示「未接入」 | §8（`PROMETHEUS_URL` 没配或容器网络不通；单查 600ms 超时就降级，不代表集群挂了）|
| 概况页「图片存储」没有百分比/写满天数 | §8（解码顺序是 `OSS_CAPACITY_BYTES` → MinIO 卷探测；两个都拿不到才只报已用字节与增速。探测链路看 §8.4）|
| 概况页二手仲裁数字带「+」 | §8（案件状态在 `arbitrations_ciphertext` 里，SQL 数不出总数，按 50 条取样给下界）|
| 概况页客诉预警比「未结工单」少 | §8（`staleFeedbackCount ⊆ openFeedbackCount`，只统计首响逾期且未回复的工单）|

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

### 1.9 一次性废止升级前的对象存储签名链

图片下载 API `GET /api/v2/media/{id}/download-url` 现在返回同源 `/api/v2/media/{id}/content`，
图片字节由应用按每次请求重新检查当前学校 `forum.detail`、媒体关联与读者权限后返回。
旧版本曾签发 S3 预签名 GET，学校策略变更不会撤销已签发 URL。切换到代理读取时，应在启用策略写入前完成一次性对象存储 IAM 凭据轮换，停用旧主体，使升级前 URL 失效。此轮换是版本切换操作，不在每次学校策略发布时执行。

切换顺序、验证与恢复动作见 [V2-EXTERNAL-BLOCKERS.md §6.3a](./V2-EXTERNAL-BLOCKERS.md)。切换期间必须先停掉全部可用旧凭据签名的服务实例和签发任务，再让所有新实例使用新 IAM 凭据，验证新应用读取后禁用旧主体，确认旧 GET/PUT URL 被对象存储拒绝，最后开放学校策略写入。不能让旧实例在新用户部署后继续生成旧签名。

旧下载、管理员预览、导出和待上传签名 URL 会随旧主体停用而失效。图片调用方重新请求下载 URL。学生认证待上传材料通过本人认证接口重新获取上传位，再上传并确认当前 evidence version。管理员审核预览、履约证据与导出由各自业务入口重新读取授权事实并签发新地址或重新生成导出。各对象存储适配器的用户停用、凭据撤销及 URL 失效语义需在目标 provider 上单独验证。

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
- **死信有告警，缺的是成因**：`V2DlqNotEmpty`（`docker-v2/monitoring/rules/v2-alerts.yml:173`，critical、`for: 1m`）按队列名正则覆盖**全部** `feige.v2.*.dlq`（不只是资金那条 `V2DeadLetterOpen`），指标来自 rabbitmq 的 prometheus 插件（`prometheus.yml:28` 的 `feige-v2-rabbitmq`）。真进程里已量到过实例——W8 的畸形报文用例（`V2EventBackedE2EIT`）在认领自己那条之前，`feige.v2.search.dlq` 里就排着**真实事件**的原件（本轮 foreign=1）：这会叫醒人，但叫完之后为什么死信只能靠日志猜，因为 `inbox_event.result_summary` 只存异常类名（台账 §50.5-3）。切换窗口内除了看告警，还要按发布检查清单 §8 的日志哨兵查一次
  `unknown delivery tag`（该类盲区目前唯一可复核的替代判据；W8 全量套件的两次读数：
  `cf4700c9` 之前的 HEAD=`c65fe29c` 是 6 条，之后的 `7d9155b3` 是 0 条）。
- 重放要有授权事实：`event_replay_request`。人工把 DLQ 里的钱类消息直接推回业务队列是禁止动作。
- ⚠️ **手动 ACK 的真相在代码里，不在这两行 yml 上**：`V2EventConsumerConfiguration:125`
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

### 2.5 订单已终态而钱到账（孤儿支付）

买家在超时关闭后再从旧支付页付款，渠道会把"支付成功"投到一笔 `CLOSED`/`CANCELLED` 的订单上。
交易域**不改订单状态、不认领这笔钱**，但会在 `trade_order_move` 落一条 `action='secondhand.payment-orphan'`
的审计（`reason='payment.succeeded:<messageId>'`，前后五轴同值），同一 `messageId` 重投不会再刷第二条。

```sql
SELECT HEX(aggregate_id) AS order_id, tenant_id, reason, approval_ref, moved_at
  FROM trade_order_move
 WHERE action = 'secondhand.payment-orphan' ORDER BY moved_at DESC LIMIT 50;
```

查出来的每一笔都是"钱在担保持有账户里而没有订单指向它"，处置只有开退款工单一条路——回调不会自动退款，
自动退会绕过退款闸与仲裁态约束。判据：`SecondhandStateMachineTest#paymentArrivingAfterTerminalOrderIsRecordedNotSwallowed`。

### 2.6 死信积压处置（OPEN 滞留 >24h，R-115）

- **症状**：`V2DeadLetterOpenStale`（critical，同批 OPEN 死信超 24h 未归零）或 `V2DeadLetterOpenBacklog`（warning/30m）。
  staging 已知实例：4 条 OPEN 滞留 12-15 天（`chat.messageRouted`×3 + `announcement.published`×1，均 Category.NOTIFY）。
- **两边各查一次**（§2.4：DB 表与 broker DLQ 会分手，单边为空不代表另一侧干净）：

  ```sql
  -- DB 侧：state=OPEN 事实行（指标 feige_v2_dlq_open_count 的读数来源）
  SELECT event_type, COUNT(*) AS open_cnt,
         MIN(create_time) AS oldest, MAX(create_time) AS newest
  FROM dead_letter_event WHERE state='OPEN' GROUP BY event_type;
  ```

  ```bash
  # broker 侧：DLQ 队列深度
  docker exec feige-v2-rabbitmq rabbitmqctl list_queues name messages_ready | findstr dlq
  ```

- **成因定位**：`inbox_event.result_summary` 只存异常类名（台账 §50.5-3），按 event_id 翻应用日志找堆栈；
  quorum 队列 `x-delivery-limit` 到数死信是 broker 行为、表里零行（§2.4 W8-E2E-P0-8）。
- **处置步骤**（按类分流，禁止一刀切）：
  1. NOTIFY 类（chat.messageRouted / announcement.published 等）：非资金。二选一——
     ①登记契约漂移放弃原因（`DeadLetterEntry#abandon`），或 ②授权重放（`DeadLetterReplayService#replay`）。
  2. 资金/交易类：**禁止**人工把 DLQ 消息直接推回业务队列；必须先登记 `event_replay_request`（带 approverId），
     由重放服务执行。
  3. 红线：禁止 `UPDATE dead_letter_event SET state='CLOSED'` 消警、禁止删行。
- **验证**：

  ```sql
  SELECT COUNT(*) FROM dead_letter_event WHERE state='OPEN';   -- 期望 0（或仅剩已登记放弃的）
  ```

  Prometheus `feige_v2_dlq_open_count{event_type="..."}` 回落 0、告警 resolved；
  broker 侧对应 `feige.v2.*.dlq` 的 messages_ready=0。
- **环境备注**：staging 死信数量本地不可直读（无 mysql CLI / 无隧道），处置前读数须在 staging 运维窗口执行并留痕。
### 2.7 平台收入户（V97 只覆盖存量学校）

`V97__seed_platform_revenue_account.sql` 在迁移执行时给**当时已存在的每所学校**播一行 `PLATFORM_REVENUE`
（每个 `tenant_id` 一行、`account_nature='REVENUE'`、CNY、余额 0，id 为确定性 UUIDv7）。
**之后新建的学校不会被自动补上**：`SettlementLegPlanner.requireRevenue()` 会以 `RESOURCE_NOT_FOUND`
拒绝需要收入科目的结算（佣金结不进收入户，只能停在担保持有户上）。

新学校上线后，重新执行 V97 文件里那条 `INSERT ... SELECT` 即可——它按 `school` 表逐校播种、
`NOT EXISTS` 守住重复，已经播过的学校不会多出行。不要手工改目标账户的 `id` 或余额：
`PublicId` 只接受 UUIDv7，余额只能由分录推进。

判据：`PlatformRevenueSeedIT`（真库：播下的行能被真仓储读出、重复执行不重复、U97 不删动过账的行）。

另外：资金侧**不再接受** `tenant_id` 为空的"全平台公共账户"——读取端对空租户按缺列处理，
此前那条 `tenant_id IS NULL` 回退是纸面功能（真有一行 NULL 时查询会报缺列而不是回退）。
所以"全平台一个收入户"不是可配置项：要么按校各一个（当前形状），要么以后做"上划"归集。

### 2.8 天阙（随行付）渠道：两套协议与按校商户号

天阙渠道有**两套并列协议**，由 `feige.v2.payment.tianque.protocol` 二选一，装配语义完全不同：

- `paas`（PaaS 开放平台 `paas.tianquetech.com`，RSA 通用报文，金额单位**元**）：出站全量
  （统一下单 `/order/jsapiScan`、支付查询、退款、退款查询）+ 平台公钥 RSA 回调验签。
  必填六项（org-id / gateway-url / appid / notify-url / merchant-private-key / platform-public-key）
  缺一**启动即失败**（fail-closed）；商户号按校独立登记：`merchant-tenants`（mno→租户，回调归属）
  与 `tenant-merchants`（租户→mno，下单收单主体）两向必须互相印证，半配置起不来。
  学校收款账号挂天阙时另需 `feige.v2.payment.tenant-channels.<租户ID>=TIANQUE`（渠道覆盖，
  客户端建议渠道被改写，小程序无需感知）。网关地址必须 https 公网——内网/环回/保留地址在
  外呼前被 `GatewayUrlGuard` 拒绝（含 DNS 重绑定形态）。
- `legacy-md5`（历史聚合渠道，**缺省**）：只有 MD5 回调半区，出站显式拒绝（503）；单商户号
  `merchant-id`/`merchant-key`，且商户号必须同时钉进 `wechat.merchant-tenants`。**配了
  PaaS 的商户号映射却停在 legacy-md5 会启动失败**（配置意图与协议矛盾，明确报错而不是静默忽略）。

回调应答是渠道文档钉死的 `{"code":"success","msg":"成功"}`（字段名 `msg`、小写 success），
未正确应答渠道重试 10 次——幂等由回调收件箱三元组承担。管理端"系统设置 → 支付渠道配置"页
按协议渲染各自字段的配置状态与商户路由（只读，密钥只存在部署环境）。

### 2.9 凭据保险柜与收款开关（V119，管理后台自助）

后台"系统设置 → 支付渠道配置"页除了只读的环境变量状态区，还有 **凭据保险柜区**（V119）：

- **上传/更新凭据**（平台管理员，`settings.payment.manage`）：微信（AppID/商户号/证书序列号/
  APIv3 密钥/商户私钥 PEM/平台证书 PEM）与天阙 PaaS（机构编号/网关地址/AppID/私钥/平台公钥）
  在对话框粘贴保存。服务端**先验证材料**（构造网关即解析 PEM/密钥，坏材料 400 拒绝且现网
  装配不变）→ AES-256-GCM 加密落库（`payment_channel_config`，密钥从部署密钥域分离派生
  `feige.v2.payment.config.v1`，AAD 绑定渠道名）→ 原子换入运行时注册表 → **立即生效，无需重启**。
- **明文只进不出**：任何响应/审计/日志不回显材料；页面表单提交后即清空；状态视图只有
  来源（ENV=部署环境 / DB=保险柜）、启停、非机密标识尾缀。每次变更落 operation_audit
  （PAYMENT_CONFIG_SAVE / PAYMENT_CONFIG_TOGGLE，只记渠道与版本）。
- **收款开关（kill switch）**：每渠道可随时启用/停用（也仅平台管理员）。停用后新支付意图
  立即 503（充值/二手/跑腿/会员入口的 ChannelPaymentSupport 可用性闸）；**在途订单的回调
  确认、退款、查询链路不受影响**。开关落库，重启不丢。
- **优先级**：保险柜行存在且启用时覆盖环境变量装配；只翻开关不传凭据时落"空束行"
  （凭据仍只在部署环境）。**解密失败（如部署密钥轮换后）fail-closed 到环境装配**，状态页
  点名"解密失败需重存"，绝不带着空网关假装可用。
- **密钥轮换的代价**：轮换 `JWT_REFRESH_SECRET` 等派生源后，旧密文解不开 → 全部渠道回退
  环境装配；在后台逐渠道重新保存一次凭据即完成迁移。

### 2.10 资金流水（管理端只读全景）

`GET /api/v2/admin/funds/ledger`（管理后台"交易与订单 → 资金流水"，`finance.ledger` 细粒度权限键）
按管理员令牌里的租户读本校全部账本分录：充值、支付入账、退款、提现出款、结算、冻结解冻、
红冲同表呈现，金额恒正、方向由 `direction` 表达、`balanceAfter` 是落账后槽位余额。
跨校读取在该端点结构性不可达（租户谓词钉在仓储层）。排查"钱对不对"时先看这张表，
再按 `businessEventId` 去对支付单/结算单——分录是追加式不可变事实，页面上没有任何写动作。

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
- 客户端 IP 的还原由 `server.forward-headers-strategy=native` 启用的 Tomcat RemoteIpValve 承担
  （默认信任 RFC1918 内网代理，网段可经 `server.tomcat.remoteip.internal-proxies` 覆写；
  2026-10-18 从 `framework` 改回：framework 的 ForwardedHeaderFilter 不校验可信代理、取 XFF 最左值，
  客户端自带假 XFF 可绕限流与 IP 白名单。nginx 侧同时把 XFF 覆写为 `$remote_addr`）。
  代理不在信任网段时 `getRemoteAddr()` 停在代理地址，限流按代理 IP 归集 → 表现为"全站一起被限"。
  （2026-10-13 清理：原 `TRUSTED_PROXY_PREFIXES` 环境变量与 `feige.v2.security.trusted-proxy-prefixes`
  键从没有任何代码消费，已连同 compose 强制要求一并删除，别再按旧文档配它。）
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

这几条都有编号卡片或绿用例兜着，**不要**在没读卡片前"顺手修一下"或把测试改绿。

## 8. 运营概况页（`/v2/overview`）的指标口径与配置

这一页回答四件事：今天有多少人来过、产生了什么内容与成交、哪几件事等我拍板、系统还撑不撑得住。每枚数字都能点进对应的列表页；**页面不接受手填数字**，读不到的事实下发 `available=false` 或 `null`，前端显示「未接入/—」，不拿 0 冒充。

### 8.1 接口与权限

| 接口 | 用途 | 权限键 |
|---|---|---|
| `GET /api/v2/admin/stats/overview?from&to&rangeDays` | 窗口指标 + 队列存量 + 漏斗 + 存量事实（在售/均价/跑腿待接单/当日 DAU）+ 按天序列 | `overview.read` |
| `GET /api/v2/admin/system/health` | 服务器 / 数据库 / 存储 / 集群 四格，各带 `available` 位 | `overview.read` |
| `GET /api/v2/admin/secondhand/disputes?state=FILED&limit=50` | 二手仲裁待裁（订单维度客诉） | 裁决权限（同现有仲裁页） |
| `GET /api/v2/admin/contents/{id}/comments`、`GET /api/v2/admin/users/{id}/timeline?type=comments` | 评论治理台（`/v2/comments`）的两条检索入口 | `forum.contents` |

### 8.2 口径表

| 页面格 | 事实源 | 口径 | 读不到/为空时 |
|---|---|---|---|
| 今日访客（DAU） | `device_session` | 当日 00:00Z 起签发、按 `account_id` 去重 | 0（真 0，不是占位） |
| 发帖 / 评论 | 内容、评论表 | 窗口内新建行数 | 0 |
| 二手在售 / 均价 | `secondhand_listing` | `state IN (LISTED,RESERVED) AND deleted_at IS NULL`；均价 = `AVG(price_minor)` | 无在售时均价为 `null`，页面显示「—」 |
| 二手发布 / 成交额 / 平台佣金 | 订单、`secondhand_fee_snapshot` | 佣金按 `paid_at` 归日，取 `platform_revenue_minor` | 0 |
| 跑腿待接单 | `errand_order` | `order_state IN (CREATED,PAID) AND rider_id IS NULL` | 0 |
| 跑腿完成 / 成交额 / 平台抽成 | `errand_order` | 抽成取 `platform_fee_minor`，按 `paid_at` 归日 | 0 |
| 客诉预警 | `feedback_ticket` | `OPEN` 或 `HANDLING` 未回复工单使用冻结的首响期限。没有冻结期限的 `OPEN` 工单，概况页沿用创建后 24 小时的预警 | 0。始终是未结工单数的子集 |
| 二手仲裁 | `secondhand_order_arbitration` | 取样 50 条 `state=FILED`，`hasMore` 时显示 `N+` | 请求失败显示「—」 |
| 集群 | Prometheus | `100*avg(1-rate(node_cpu_seconds_total{mode="idle"}[5m]))`、`100*(1-sum(node_memory_MemAvailable_bytes)/sum(node_memory_MemTotal_bytes))`、`sum(up)`、`count(up)` | 未配 URL 或查询失败 → `available=false` + 原因 |
| 图片存储 | `media_object` + Prometheus | `SUM(byte_size)`、`COUNT(*)`、`mime_type LIKE 'image/%'` 张数；分母 = `OSS_CAPACITY_BYTES`＞0 用它（`capacitySource=CONFIG`），否则取 `minio_cluster_capacity_usable_total_bytes`（`capacitySource=MINIO`）；剩余优先 `minio_cluster_capacity_usable_free_bytes`；写满天 = 剩余 ÷ 近 7 天日均新增 | 两个来源都没有 → `capacityBytes=0`、`capacitySource=null`，百分比与写满天数均为 `null` |

二手客服值守使用 PC「反馈工单」的「仅看响应逾期」或「仅看结案逾期」筛选，打开工单详情可分派、接管或升级。历史关联工单没有冻结期限，仍可在默认队列中接管，并为已受理但未回复的工单发送首次回复。回复和结案后，提交人可在站内系统通知及「我的反馈」查看进度。

### 8.3 两处「看起来像缺口」的设计，不是漏做

1. **评论没有待审队列。** 评论状态机只有 `VISIBLE / DELETED / HIDDEN_BY_REPORT`（`CommentStatus`），正文以密文存在 `content_comment.body_ciphertext`，拿不到低成本的全站评论流。所以治理台只提供「按内容 ID 看整串 / 按作者 ID 看时间线 + 隐藏」，页面上明写不提供全站评论流。
2. **仲裁计数是下界。** 案件状态在 `secondhand_order_arbitration.arbitrations_ciphertext` 的密文 JSON 值列表里；表上只有 `has_open_case` 布尔投影（"该订单还有未结案"，由写路径同步维护、投影 worker 回填，`NULL` 表示尚未投影），数不出 `FILED` 细分。所以页面取 50 条样本按 `state=FILED` 数，满了就显示 `N+`。注意这枚投影回答的是"订单有没有未结案"，与"待裁 FILED 案件数"不是同一口径，别拿它去替换卡片数字，否则会出现卡片数 ≠ 点进去条数。

### 8.4 两个可选配置

| 变量 | 放在哪 | 不配时的表现 |
|---|---|---|
| `PROMETHEUS_URL` | compose 已默认 `http://prometheus:9090`（同网）；k8s 需在 overlays 的 ConfigMap 补同键 | 集群格 `available=false`、detail「PROMETHEUS_URL 未配置」，页面显示未接入；图片存储也失去自动探测，退回只看 `OSS_CAPACITY_BYTES` |
| `OSS_CAPACITY_BYTES` | `docker-v2/.env`（模板默认 `0`＝自动探测）；k8s ConfigMap 同键 | 留 `0` 时后端自己从 Prometheus 读 MinIO 卷容量，页面容量行标「自动探测」；云 OSS（没有 MinIO 指标可抓）必须人工填套餐容量，此时标「人工配置」 |

容量自动探测的完整链路（compose 拓扑已就位，缺一段就退回「容量未接入」）：

1. MinIO 打开匿名指标：`minio` 服务必须有 `MINIO_PROMETHEUS_AUTH_TYPE: "public"`（9000 已映射宿主机，宿主机不可信时改回 `jwt` 并显式填 `OSS_CAPACITY_BYTES`）。
2. Prometheus 抓 MinIO：`docker-v2/monitoring/prometheus.yml` 的 job `feige-v2-minio`（`metrics_path: /minio/v2/metrics/cluster`、`targets: ["minio:9000"]`），`/targets` 里该 job 必须 `up`。
3. 后端读指标：`PROMETHEUS_URL` 可达即可，`SystemHealthProbe` 查 `minio_cluster_capacity_usable_total_bytes` / `_free_bytes`，结果缓存 60 秒。
4. 自查一行命令（在 backend 容器里打 Prometheus，绕开登录）：

```bash
docker exec feige-v2-backend-2 sh -c \
  "curl -s 'http://prometheus:9090/api/v1/query?query=minio_cluster_capacity_usable_total_bytes'"
```

**两个口径不要混着看**：图片存储格的「已用」始终是 `media_object` 的字节合计，而 MinIO 自己的 `minio_cluster_usage_total_bytes` 只在对象真的写进桶后才增长。`OSS_ENABLED=false` 时库里可能有若干条对象记录、桶里却是空的（2026-11-30 实测：表内 17 条 / 1,912,902 字节，桶内 24,601 字节），此时页面显示的是「库里登记了多少」，不是「桶里占了多少」——要判桶内真实占用，直接查 `minio_cluster_usage_total_bytes`。容量分母取的是卷容量（同一块盘），与这两个口径都无关。

集群格单次查询超时 600ms、结果缓存 30s；首查失败即短路，不会把整页拖慢。Prometheus 没采 node_exporter 时 CPU/内存为 `null`、但 `up` 有数时仍判 `available=true`。

### 8.5 怎么验

- 业务口径：`V2AdminReadControllerTest`（65 例，含 `/stats/overview` 的窗口、租户边界、队列 9 字段）与 `SystemHealthProbeTest`（8 例：未配 URL、正常读数、查询失败、容量 0、容量非 0 但读不到库、MinIO 自动探测、配置优先于探测、探测空结果回落）。
- 契约面：`node scripts/v2/check-contract-sync.mjs`（G 段查询参数 97/97 绑定、筛选值域 70/70）。
- 表达式是否在现网 scrape 上有效：直接在 Prometheus 里打上面四条 PromQL；`status=success` 且 `data.result` 有非空向量即为有效。

## 9. 相关文档

- [V2-RELEASE-CHECKLIST.md](./V2-RELEASE-CHECKLIST.md) — 上线检查清单（门禁、开关、回滚判据）
- [V2-RECOVERY-DRILL.md](./V2-RECOVERY-DRILL.md) — 恢复演练：可执行脚本 + 本轮实测输出
- [../architecture-v2/OBSERVABILITY.md](../architecture-v2/OBSERVABILITY.md) — 指标与告警契约
- [../architecture-v2/RBAC-AND-RECOVERY.md](../architecture-v2/RBAC-AND-RECOVERY.md) — 细粒度权限与密保找回契约（V71/V72）
- [../architecture-v2/RPO-RTO.md](../architecture-v2/RPO-RTO.md) — 恢复目标与依据
- [../architecture-v2/CONFIGURATION.md](../architecture-v2/CONFIGURATION.md) — 配置项事实源
- [../architecture-v2/PERFORMANCE-BASELINE.md](../architecture-v2/PERFORMANCE-BASELINE.md) — 性能基线与口径
- [RELEASE-AND-ROLLBACK.md](./RELEASE-AND-ROLLBACK.md) / [DATABASE-MIGRATIONS.md](./DATABASE-MIGRATIONS.md) — 旧应用历史归档，不适用于 V2
