# B-3 真进程实测：V2 后端第一次真的起来，三道闸门与两条切换判据逐项验证

> 台账里 B-3 长期挂着"待环境"。本轮把它变成可执行台本并跑完：docker-v2 的三个依赖 + 真 jar + 真进程。
> 结论先说：**V2 进程可以启动**（`Started FeigeV2Application in 5.123 seconds`），
> 三道闸门（版本 426 / 限流 429 / 停写 503）与两条切换判据（ready / migrations）行为与契约一致；
> 但真进程一跑就抓出 **3 个静态检查全绿的交付面缺陷**（见 §4）。

## 0. 运行身份（本文件每个数字都出自这一套）

| 项 | 值 |
|---|---|
| 树 | `C:/Users/Admin/AppData/Local/Temp/fg-L8`，branch `qoder/L8-0921`，起点 HEAD `8e0083d3` |
| 代码状态 | HEAD + 本工作树未提交改动（docker-v2 修复 + 迁移判据装配修复） |
| 进程 | `java -jar server-v2/feige-bootstrap/target/feige-campus-v2.jar`，Temurin 21.0.11，端口 8192 |
| jar | 59,330,753 B，2026-09-21 09:02 由 `mvn -B -ntp -o -pl feige-bootstrap -am -DskipTests package` 产出（9.6s） |
| 依赖 | docker-v2 栈：MySQL 8.4.11（127.0.0.1:13306）、Redis 7.4（16379）、RabbitMQ 3.13（15672） |
| compose 镜像 | `feige-v2-mysql@sha256:577e0e15…b393`（自建，烘 my.cnf）；`rabbitmq:3.13-management-alpine` |
| profile | `SPRING_PROFILES_ACTIVE=prod`（不是 dev：dev 有内置弱密钥，会掩盖密钥校验） |
| 密钥 | 一次性值，来自 Temp 里两个凭据文件（仓库外、未入库；**不是**"0600"——这台宿主上 chmod 不生效，理由与实测见 `mysql-init-silent-loss.txt` 身份段）；`RSA_PRIVATE_KEY` 故意填非法值（见 §5） |
| 限流规则 | 启动参数注入：`rules[0]=/api/v2/auth/login→login`、`rules[1]=/api/v2/admin/→admin-read`（缺省 `rules: []` 不过滤任何路径） |
| 事件传输 | `EVENTS_TRANSPORT=memory`（B-3 判的是观测面与闸门；outbox→rabbit 真投递要业务数据，未做，见 §6） |
| 台本 | `Temp/fg-v2-b3-run.sh`、`fg-v2-b3-probe.sh`、`fg-v2-b3-writegate.sh`、`fg-v2-b3-metric-sites.sh`（一次性 driver，**未入库，收尾轮已随 Temp 清理删除**）。删除后本文件的可复跑依据就是 §0 这张身份表（jar 路径、profile、端口、注入的两条限流规则、事件传输）+ §2 表里逐行的请求形状与期望/实测；那四个脚本做的只是把 §0 的参数拼成一条 `java -jar` 和若干 `curl`，没有携带本文件之外的判据。 |
| 时间 | 2026-09-21 08:33 ~ 09:15（Asia/Shanghai） |

裸 `java -jar` 就能起（除 DB_HOST/DB_PORT/REDIS_*/RABBIT_* 与五个密钥外无必需参数），因为
`server-v2/feige-bootstrap/src/main/resources/application.yml` 的缺省值本轮被改成与实际交付面一致（§4-3）。

## 1. 真库安装（顺带把 VC-170 的尾巴打在真 MySQL 上）

第一次 `java -jar` 对全新卷执行 Flyway：日志 `Migrating schema feige_campus_v2 to version "1 - v2 baseline"`
一路到 `"23 - payment biz ref"`，进程启动耗时 5.1s。同一时刻用 `feige_v2_app` 直接回读：

```
rows=23  applied=23  failed_rows=0
head_by_installed_rank=23
max_lexicographic=9          ← 字典序 head 与 rank head 真的不同，A3 变异不是假想敌
tables_in_schema=111
```

`/api/v2/health/migrations` 给出 `{"currentVersion":"23","migrationsApplied":23,"failed":false}` ⇒ 判据
的三个字段与库内事实逐字对齐（不是自造入参）。

## 2. 三道闸门

| # | 请求 | 期望 | 实测 |
|---|---|---|---|
| 1 | `POST /api/v2/auth/login`，无 `X-Client-Version` | 426 | `426 CLIENT_UPGRADE_REQUIRED(10006)` ✓ |
| 2 | 同上，`X-Client-Version: 1.9.9` | 426 | 426 ✓ |
| 3 | 同上，`X-Client-Version: not-a-version` | 426（解析失败按旧客户端） | 426 ✓ |
| 4 | 同上，`X-Client-Version: 2.0.0-beta` | 与 2.0.0 同版（点分十进制只比数字段） | **400**（闸门放行，落到校验）✓ |
| 5 | 同上，`X-Client-Version: 2.0.0` | 放行 | 400 `VALIDATION_FAILED(10001)` ✓ |
| 6 | 连续 login（档位 capacity=5、refill=5/60s） | 用满即 429 | 第 4 次起 `429 RATE_LIMITED(70001)` + `Retry-After: 11` + `retryable:true` ✓ |
| 7 | `GET /api/v2/admin/users` 无版本头 / 有版本头无 token | 426 / 401 | 426 / `401 TENANT_CONTEXT_MISSING(30004)` ✓ |
| 8 | `GET /api/v2/health/*`、`/actuator/**` 无头无 token | 不被闸门与认证拦 | 200（503 时也 200-语义可读）✓ |

第 6 行的"第 4 次而不是第 6 次"不是矛盾：§2 表里第 4、5 两行已经吃掉 2 个令牌（它们通过了闸门），
5−2=3 ⇒ 第 4 次命中。这恰好证明桶是按 principal 累计、跨请求形状共享的，而不是"每次调用新建一个桶"。

停写闸门（`FEIGE_V2_WRITE_GATE_FILE` 指向一个文件，**不重启进程**，逐状态改写）：

| 闸门文件 | ready 里的 `writeFrozen` | 写请求（register） | 支付回调（无版本头） | `feige_v2_write_frozen` |
|---|---|---|---|---|
| `true` | false / 200 | 400 校验失败（放行） | 503 `CAPABILITY_NOT_CONFIGURED(10008)` | 0.0 |
| `false`（热改） | **true** / 200 | **503 `WRITE_FROZEN(10007)`** | 同上（不被停写拦） | 1.0 |
| 文件删除 | true / 200 | 503 WRITE_FROZEN | 同上 | 1.0 |
| `yes`（非预期值） | true / 200 | 503 WRITE_FROZEN | 同上 | 1.0 |
| `" TRUE\n"`（trim + 忽略大小写） | false / 200 | 400（放行） | 同上 | 0.0 |
| 恢复 `true` | false / 200 | 400 | 同上 | 0.0 |

三条口径同时被钉住：①`kubectl patch configmap` 那条热通道真的生效（不重启就翻）；②"读不到就停写"
的不对称处置成立；③停写窗口里回调仍然进得来（否则支付侧会丢回调），只有业务写被挡。
`/api/v2/health/ready` 在整个停写期间**始终 200 UP**，仅 `writeFrozen` 字段变化 ⇒ 脚本可以区分
"没起来"（503）与"起来了但停着"（200 + writeFrozen=true），这正是契约里两条判据要的形状。

## 3. 观测面与告警的对照（真进程口径）

virgin 进程 `/actuator/prometheus`：491 行 / 119 个 `# HELP`。`feige_v2_*` 家族**恰好 3 个**：
`feige_v2_http_requests_total{errorCode,method,route,status}`、
`feige_v2_rate_limit_rejected_total{scope}`、`feige_v2_write_frozen`。

这与 `check-metrics-contract.mjs --json` 的 `registrationCount=3 / covered=[这 3 个] /
unregisteredReferenced=13` 完全一致（门禁没有把"文档里声明"当成"进程里存在"，这条我核过）。

由此得到两条 B-3 才看得见的事实：

1. **`docker-v2/monitoring/rules/v2-alerts.yml` 里 13 条告警引用的指标在 V2 代码里没有生产者**，
   含 `V2LedgerImbalance`（`feige_v2_ledger_imbalance_total > 0`，动作是"立即关闭写入口"）。
   它们在 `OBSERVABILITY.md` 第 7 节已逐条登记（门禁 C6 要求），但**读告警文件的人看不到这一点**：
   值班在 rules 里看到 13 条永远不会亮的规则，其中最要命的那条恰好是账本不平。已在这份 rules 里
   逐条就地标注（见 §7 修复清单第 6 条），并把"双向校验标注"（C10）登记为下一轮卡。
2. `feige_v2_rate_limit_rejected_total` 有生产者却**没有任何告警引用**（机制装好、观察没接）。
   与 1 是同一族的两半，本轮只如实登记，不顺手补告警（阈值该跟档位还是跟 scope 是口径问题）。

已知边界（本轮不改）：闸门/限流/认证阶段被拒的请求，`route` 维度落成 `UNMAPPED`
（过滤器在路由之前，拿不到 handler 模板）。后果：按 route 分组的 429/426 看不到是哪个路径被限。
实测样本：`feige_v2_http_requests_total{errorCode="RATE_LIMITED",route="UNMAPPED",status="429"} 7.0`
vs 同一 URL 放行后 `{route="/api/v2/auth/login",status="400"}`。

## 4. 真进程才暴露出来的 3 个缺陷（静态检查当时全绿）

4-1 **RabbitMQ 零用户 ⇒ 切换判据永远 503**。详见 `rabbitmq-zero-users.txt`。
`load_definitions` 让 broker 跳过默认账号播种，而仓库那份定义里刻意不含 users ⇒
`RABBITMQ_DEFAULT_USER/PASS` 等于不存在 ⇒ 后端 `PLAIN login refused: user 'feige_v2'` ⇒
readiness 分组里 rabbit 探针 DOWN ⇒ `/api/v2/health/ready` 恒 503 ⇒ `blue-green-deploy.ps1`
第 5 步永不放行。当时 `compose config -q`、`up -d` 退出码、`rabbitmq-diagnostics ping`、
`compose ps` 的 healthy 全绿。

4-2 **迁移判据在真进程里恒 503 `NO_FLYWAY_ENDPOINT`**。
`V2WebConfiguration` 原来注入自动配置的 `FlywayEndpoint`，而它带 `@ConditionalOnAvailableEndpoint`；
交付清单的 exposure 只有 `health,info,prometheus,metrics` ⇒ 那个 bean 在 prod 形态从来不创建 ⇒
切换脚本第 4 步的判据从来没给过 200。**更糟的是单测把这件事钉成了契约**：
`V2WebConfigurationWiringTest` 原先断言的正是"端点缺席时报 NO_FLYWAY_ENDPOINT 且照样起得来"，
26 条相关用例全绿。改为在装配处用上下文自己构造端点（`new FlywayEndpoint(context)`），
装配不再吃 exposure；`NO_FLYWAY_ENDPOINT` 这个原因码退役，"没有 Flyway bean"仍报 `NO_FLYWAY_BEAN`。
新增用例 `judgeSurvivesShippedExposureList` 把"清单不含 flyway" 与"判据仍可用"钉在同一处，
并配 A12 变异（把 flyway 塞进 exposure 会让该用例红），防止下一个人沿"扩大公开面"这条省路修它。
复跑：`Tests run: 26, Failures: 0`（4 个测试类），进程侧 `{"currentVersion":"23",…}` 200。

4-3 **配置缺省值指向"仓库里任何脚本都不创建的东西"**（同一族第三种形状）：
`application.yml` 里 `spring.datasource.username` 缺省 `feige_app`、`spring.rabbitmq.username`
缺省 `feige`、缺省 jdbc URL 写 `serverTimezone=UTC`（其余 20+ 条 URL 与库的 +08:00 都是 Asia/Shanghai）。
真进程第一次连库报的就是 `Access denied for user 'feige_app'@'172.19.0.1'` —— 只看 1045 猜不到
"这个名字根本没人创建"。三条缺省值已对齐实际交付面；改完重新打包后由 §1 的真进程启动验证。

## 5. 顺带确认的两条（不是本轮改的）

* `RSA_PRIVATE_KEY` 在 **V2 没有任何消费方**：全仓 `server-v2` 里既无 `rsaPrivateKey` 绑定也无 RSA 解密路径
  （唯一的 RSA 用途是微信商户私钥 `WECHAT_MERCHANT_PRIVATE_KEY_PEM`）；而 compose 用 `:?` 强制要求它、
  `CONFIGURATION.md` 把它写成"敏感字段传输解密"。本轮**以非法值 `b3-not-read-by-any-v2-code` 注入并成功
  启动、签发**（§2 的 426/429 用例都拿到了真响应）⇒ 证伪了"V2 读它"。已登记（下一轮把这条硬要求摘掉，
  或按 `OBSERVABILITY.md` 的口径写明"当前无消费方"）。
* `VirusScanGateway 使用拒绝式实现`、`CAPABILITY_NOT_CONFIGURED(10008)`：两处 fail-closed 桩按设计工作
  （未配置就显式拒绝，不静默放行），启动日志 0 条 ERROR。
* Flyway 11.7.2 对 MySQL 8.4 打出 `Flyway upgrade recommended: … latest supported version of MySQL is 8.1`：
  本栈目标是 8.4，实测 23 条迁移全过，但这是厂商未测试组合 ⇒ 登记为风险项，不写成"已验证支持"。

## 6. 还没验的（不写成已验）

1. ~~`--profile mysql-ha` 整链~~ —— **本条已在同日补做并推翻多处假设，见
   `docs/evidence/VC-175/mysql-ha-drill.txt`**：副本从零建通道、GTID 对齐 1-210、
   主库写→副本读、副本写被 1290 拒。当时写"没跑过"是真的，跑出来的是四个缺陷
   （只读护栏烘进 `[mysqld]` 会把镜像自己的设密步骤撞成 1290，进而让 initdb.d 整体跳过）。
   本条**剩下没跑的**只有 PITR 的回放侧与"副本提主"的完整台本（见下第 3 条与 runbook）。
   主库侧 `feige_v2_replicator` 已实测建出（回读 4 个账号）；副本脚本的探测与回读断言现已真跑过。
2. outbox → RabbitMQ 的真投递（要业务事件；`memory` 传输下 dispatcher 不发网）。
3. ~~`backup` 服务的 mysqldump/PITR 产物链~~ —— **同日已跑穿并修掉 5 个缺陷**，见
   `docs/evidence/VC-175/backup-restore-drill.txt`（含"备份一直产出 20 字节空 gzip 却报告全量完成"、
   "`restore-drill.ps1` 的 15 条对账从没跑到库里"）。本条真正剩下的只有 PITR **增量回放**
   （仓库无实现）与跨故障域上传分支。`scripts/v2/backup-v2.sh` + `feige_v2_backup` 账号权限面已实测。
4. 429 的**多副本共享**（Redis 热路径未接线，当前唯一存储是 `rate_limit_bucket` 表；两副本并发扣桶未测）。
5. ES profile 与 `V2_CACHE_ENABLED=true` 的缓存/穿透语义。
6. k8s-v2 形态（本轮全部在 compose 形态；闸门文件的热通道是同一份代码，但 ConfigMap 挂载未跑）。

## 7. 本轮修复清单（逐条可复跑）

| # | 文件 | 一句话 |
|---|---|---|
| 1 | `docker-v2/mysql/primary/init/01_create_v2_users.sh` | 探测换成真查询（`mysqladmin ping` 对认证失败恒 0）+ 回读 `mysql.user`/`mysql.db` 断言 |
| 2 | `docker-v2/docker-compose.yml` | mysql/redis 两条 healthcheck 从"有应答"换成"有结果"；副本换 root 真查询 |
| 3 | `docker-v2/rabbitmq/{rabbitmq.conf,render-users-definition.sh}` + compose | 账号定义与拓扑定义分文件，`load_definitions` 指目录；渲染器校验属主 uid 并回读 |
| 4 | `server-v2/feige-web/.../V2WebConfiguration.java` | 判据不吃 `@ConditionalOnAvailableEndpoint`；`NO_FLYWAY_ENDPOINT` 退役 |
| 5 | `server-v2/feige-bootstrap/.../application.yml` | 缺省用户名/时点/URL 与实际交付面一致 |
| 6 | `docker-v2/monitoring/rules/v2-alerts.yml` | 13 条"指标还没有生产者"的告警就地标注，值班读 rules 就能看到 |
| 7 | 测试 | `judgeSurvivesShippedExposureList`、`nullEndpointIsProgrammerError`、装配两条改写；A7/A10 变异重锚 + 新增 A12 |
