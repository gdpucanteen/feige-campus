# W2-F 横切专项（环境变量默认值 / PII 与日志泄露 / 硬编码中文与 i18n）逐行审查报告

> 审查范围：`server-v2/feige-bootstrap/src/main/resources/application.yml`、`docker-v2/.env.example`、`docker-v2/docker-compose.yml`、`k8s-v2/{base,overlays}/**`、`server-v2/**/src/main/**/*.java`（@Value 默认值、@ConditionalOnProperty、log.* 调用、ErrorCode.of 文案）、`apps/{mini-program,admin}/src/v2/**` 中文直写抽样。
> 时间：2026-11-09；基准 HEAD cc65c494c + 工作树改动。
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线。**
> 复核命令：每条 finding 给出可一条命令复跑的 grep 原文。

## 1. 结论摘要

- 覆盖：application.yml 全文 518 行；.env.example 215 行；docker-compose.yml 环境变量段 47 条；k8s-v2 22 个 YAML 全读；后端 main 源 1117 个 .java 中 446 个含中文 ErrorCode.of；前端 v2 557 个文件抽中文命中。
- 发现：P0 0 / P1 0 / P2 5 / P3 6；A 7 / B 3 / C 1。
- 一句话判断：横切面没有 P0/P1 阻断——EVENTS_TRANSPORT、回调白名单、能力矩阵、提现开关均有 fail-closed 或 prod guard 收口；剩余风险集中在「DB 驱动开关缺省开」与「IM 正文无 PII 正则」「i18n 完全缺位」三处，均为产品/合规决策而非代码 bug。

---

## 2. 横切面一：环境变量与默认值陷阱

### 2.1 复核命令

```powershell
# 列出 application.yml 全部 ${VAR:default}
Select-String -Path server-v2/feige-bootstrap/src/main/resources/application.yml -Pattern '\$\{[A-Z_]+:'
# 列出代码里 @Value 默认值
Get-ChildItem server-v2 -Recurse -Filter *.java | Where-Object { $_.FullName -notmatch '\\target\\|\\test\\' } |
  Select-String -Pattern '@Value\("\$\{[^"]+:' | ForEach-Object { "$($_.Path):$($_.LineNumber): $($_.Line.Trim())" }
# 列出所有 @ConditionalOnProperty
Get-ChildItem server-v2 -Recurse -Filter *.java | Where-Object { $_.FullName -notmatch '\\target\\|\\test\\' } |
  Select-String -Pattern '@ConditionalOnProperty'
```

### 2.2 变量表（表 1）

| 变量 | 缺省值 | 缺省时会怎样 | 生产是否被 guard 拦住 | 风险级别 |
|---|---|---|---|---|
| `EVENTS_TRANSPORT` | `memory`（application.yml:246；`V2InfrastructureConfiguration.java:310`） | 投递即成功、重启即丢事件；通知/审核结论触达/积分全部静默失效且无报错 | **是**：prod/staging profile 下 `V2ProductionCapabilityGuard.afterSingletonsInstantiated` 第 95-98 行硬规则拒绝启动；docker-compose:407 强制 `:-rabbit`；k8s base configmap:24 写死 `rabbit` | P2 / C（本地裸跑陷阱，AGENTS.md 已标注） |
| `FEIGE_APP_PASSWORD` | 空（application.yml:25） | Hikari 启动即失败（无密码连 MySQL） | 是：docker-compose:474-477 用 `:?必须配置` fail-closed；k8s 走 Secret | P3 / A（无风险） |
| `JWT_ACCESS_SECRET` / `JWT_REFRESH_SECRET` | 空（application.yml:189-190） | V2Secrets 校验失败拒绝启动 | 是：docker-compose:474-475 `:?必须配置`；dev profile 462-463 给硬编码占位，仅 `on-profile: dev` | P3 / A |
| `SCHOOL_ENCRYPT_AES_KEY` / `PHONE_HMAC_SECRET` | 空（application.yml:192-193） | V2Secrets 长度校验失败拒绝启动 | 是：docker-compose:476-477 `:?必须配置`；dev profile 467-468 给 base64 占位，仅 dev | P3 / A |
| `ANON_PERSONA_SECRET` | 空（application.yml:195） | 匿名发帖/评论 fail-closed 显式拒绝；非匿名不受影响 | 设计即 fail-closed，不需要 guard | P3 / A（正向设计） |
| `PAYMENT_CALLBACK_IPS` | 空（application.yml:294） | `/api/v2/callbacks/**` 一律 403 | 是：空 = 全部回调 403（fail-closed）；k8s production overlay:50 显式写空字符串提醒部署方 patch | P3 / A（正向设计，但生产首部署必须 patch 才能收回调） |
| `WECHAT_PAY_ENABLED` | `false`（application.yml:300；k8s base configmap:59） | 微信支付渠道不装配，下单/回调 503 `CAPABILITY_NOT_CONFIGURED` | 设计即 fail-closed；prod 能力矩阵要求真适配器存在，否则拒绝启动 | P2 / B（k8s production overlay 未覆盖此键，base 留 false；上线前必须 patch ConfigMap + Secret 注入全套凭据，否则生产一启动就被能力矩阵拒掉——这是好事，但发布清单必须显式列出） |
| `TIANQUE_PAY_ENABLED` | `false`（application.yml:324；k8s base configmap:65） | 天阙渠道不装配，同上 | 同上 | P2 / B（同上） |
| `FEIGE_V2_ADMIN_IP_WHITELIST_REQUIRED` | `false`（application.yml:165）；prod profile 覆盖 `true`（application.yml:502） | 非 prod profile 跑生产时 admin_ip_whitelist 空表恒放行 | 半：prod profile 强制 true；但若部署方误用 dev profile，guard 不拦 | P2 / C（发布清单必须锁定 `SPRING_PROFILES_ACTIVE=prod`，k8s 两处 overlay 均写死 prod） |
| `FEIGE_V2_CAPABILITY_ENFORCE` | 空 = 按 profile 推断（application.yml:428） | prod/staging 自动 true；dev 自动 false | 是：`V2ProductionCapabilityGuard.Settings.of` 第 62-65 行硬拒 `enforce=false` on prod/staging | P3 / A |
| `ES_ENABLED` | `false`（application.yml:353） | 搜索走 MySQL 镜像降级读路径，召回质量下降但不报错 | 否（静默降级，非 fail-closed）；k8s production overlay:18 显式 true | P2 / B（需监控搜索延迟与空结果率） |
| `V2_CACHE_ENABLED` | `false`（application.yml:344） | 内容详情/投影一律 503（拒绝式实现），不静默穿透 MySQL | 设计即 fail-closed | P3 / A（正向） |
| `OSS_ENABLED` / `VIRUS_SCAN_ENABLED` / `AI_GATEWAY_ENABLED` / `SMS_ENABLED` / `PUSH_ENABLED` / `WECHAT_SUBSCRIBE_ENABLED` | 全 `false`（application.yml:365/374/380/393/400/413） | 对应适配器 503 `CAPABILITY_NOT_CONFIGURED` | 设计即 fail-closed；prod 能力矩阵要求真适配器 | P3 / A（正向） |
| `HTTP_SSL_INSECURE` | `false`（application.yml:357） | ES 连接强制 TLS 校验 | 是：dev profile 470 覆盖 true；k8s staging overlay:17 覆盖 true（仅 staging）；production overlay:21 钉 false | P3 / A |
| `V2_LOG_LEVEL` | `INFO`（application.yml:447） | 正常日志级别 | 否；k8s staging overlay:35 写 `debug`（仅 staging） | P3 / A |
| `RATELIMIT_BACKEND` | `jooq`（application.yml:198） | MySQL 令牌桶 CAS；Redis 故障回落 DB 桶，不 fail-open | 否（性能旋钮，非安全） | P3 / A |
| `feige.v2.ratelimit.enabled` | `true`（application.yml:197） | 限流过滤器生效 | 否；测试台架 `V2EndToEndFixture.java:75` 用 `@TestPropertySource` 置 false，**非 test profile 不可达**（W1-09 BACKDOOR-2 已闭环） | P3 / A |
| `feige.v2.identity.captcha-required` | `true`（`AuthController.java:87`） | 登录/注册强制图形验证码 | 否；测试台架 `V2EndToEndFixture.java:70` 置 false，非 test 不可达（W1-09 BACKDOOR-1 已闭环） | P3 / A |
| `feige.v2.security.password-cost` | `12`（`V2InfrastructureConfiguration.java:108`） | BCrypt cost 12 | 否（性能/安全折中，12 合理） | P3 / A |
| `feige.v2.commerce.system-operator-id` | 硬编码 UUID `01988880-8888-7000-8000-0000000000c0`（`V2CommerceConfiguration.java:94`） | 超时任务/回执消费署名固定服务账号 | 否（审计归因用，文档已说明） | P3 / A |
| `feige.v2.identity.wechat.default-school-id` | `1`（application.yml:287；k8s base:51；docker-compose:498） | 微信新客无感建号落 school_id=1；若该校不存在则 404「学校 N 不存在」 | 否（部署方必须确认 school_id=1 存在且接受写入；.env.example:75-77 已注释提醒） | P2 / B |
| `money.withdrawalEnabled`（DB forum_setting，非 env） | `1`（`ForumSettingRegistry.java:200`） | forum_settings 表无该行时提现默认开启 | 否（W1-08-F001 已报；fail-open 设计，上线前必须显式 INSERT 该行为 0 或接受提现开闸） | P2 / B |
| 论坛 5+ 业务开关（`identity.registrationEnabled`/`loginEnabled`/`content.postingEnabled`/`social.commentingEnabled`/`social.dmEnabled`/`commerce.secondhandOrderEnabled`/`errand.acceptEnabled` 等） | 全 `1`（`ForumSettingRegistry.java:178-201`） | forum_settings 无该行时对应业务默认开放 | 否（W1-08-F002~F005 已报；与提现开关同构） | P2 / B |
| `DB_POOL_MAX` | `20`（application.yml:27） | Hikari 池 20 | 否 | P3 / A |
| `V2_WRITE_FROZEN` | `false`（application.yml:432） | 正常写 | 否（停写闸门是运维旋钮，非配置错误） | P3 / A |
| `MIN_CLIENT_VERSION` | `2.0.0`（application.yml:431） | 旧客户端 426 | 否 | P3 / A |

### 2.3 小节

- **没有发现「生产被默认值静默降级」的 P0/P1**：所有危险默认值（memory 事件传输、空 JWT 密钥、空支付回调 IP、空 admin 白名单）要么在 prod/staging profile 被 `V2ProductionCapabilityGuard` 硬拒启动，要么 compose 用 `:?必须配置` fail-closed，要么本身就是显式 503 的拒绝式桩。
- **真正需要 PM/部署决策的**：DB 驱动的 12 个业务开关缺省全开（`ForumSettingRegistry` 178-201 行），上线前要么接受「全量开放」要么显式 INSERT 全量关闸行。这是 W1-08 已登记的同构问题，本节汇总确认覆盖完整。
- **k8s production overlay 未覆盖 `WECHAT_PAY_ENABLED`/`TIANQUE_PAY_ENABLED`**：base configmap:59/65 留 `false`，production overlay 也不写——意味着按 base 渲染出来的生产 Pod 一启动就会被能力矩阵拒掉（因为 PaymentGatewayPort 是拒绝式桩）。这是**正向**的 fail-closed，但发布清单必须把「patch ConfigMap 打开渠道 + Secret 注入凭据」列为上线前置步骤，否则首次部署必炸。

---

## 3. 横切面二：PII 与日志泄露

### 3.1 复核命令

```powershell
# 后端日志里是否直接拼 PII 字段
Get-ChildItem server-v2 -Recurse -Filter *.java | Where-Object { $_.FullName -notmatch '\\target\\|\\test\\' } |
  Select-String -Pattern 'log\.(info|warn|error|debug)\(.*(phone|mobile|wechat|idCard|realName|address|身份证|手机号|微信号)'
# 是否存在脱敏工具类
Get-ChildItem server-v2 -Recurse -Filter *.java | Where-Object { $_.FullName -notmatch '\\target\\' } |
  Select-String -Pattern 'PhoneMask|LoginIdentifierMasker|desensit|maskPhone'
# IM 正文是否有 PII 正则（手机/微信/QQ 提取）
Get-ChildItem server-v2/feige-social -Recurse -Filter *.java | Where-Object { $_.FullName -notmatch '\\target\\|\\test\\' } |
  Select-String -Pattern 'Pattern|regex|Matcher|1[3-9]\\d{9}|wechatId|qq'
```

### 3.2 PII 出现点与脱敏表（表 2）

| # | 位置 | PII 类型 | 是否脱敏 | 证据 file:line | 风险 |
|---|---|---|---|---|---|
| 1 | 登录审计 `login_audit.identifier` | 手机号 / 邮箱 | **是**：`LoginIdentifierMasker.mask` 输出 `138****8000` / `a***@example.com`；`LoginAuditPiiTest` 钉住 | `feige-identity/.../domain/LoginIdentifierMasker.java`；测试 `LoginAuditPiiTest.java:38` | 无 |
| 2 | 跑腿联系方式（参与方视图） | 手机号 | **是**：`ErrandContactService` 对未过窗口的参与方返回脱敏号；窗口关闭后管理员拿真实号 | `feige-commerce/.../ErrandContactService.java`（测试 `ErrandContactServiceTest.java:85-124`） | 无 |
| 3 | 内容搜索出口摘要 | 帖子正文（可能含 PII） | **是**：`ContentOutletService` 按 AccessDecision 脱敏；`ContentCachePort` 缓存的是已脱敏投影 | `feige-content/.../port/ContentCachePort.java:14`；`SearchVisibilityTest.java:132` | 无 |
| 4 | 匿名内容作者身份 | 真实 authorId | **是**：出口只发 pseudonymId；`AnonymousContentMaskingTest` 全域校验 | `feige-content/.../AnonymousContentMaskingTest.java:26` | 无 |
| 5 | 学生认证审计 | 学号 / 证件照 | **不进审计**：`StudentVerificationLifecycleTest.java:363` 断言 `audit.dump()` 不含 STUDENT_NUMBER | 测试钉住 | 无 |
| 6 | 支付渠道凭据 | APIv3 密钥 / 商户私钥 | **不回显**：`V2AdminPaymentChannelConfigControllerTest:55` 断言 runtime 行无材料形态 | `V2AdminPaymentChannelConfigController.java` | 无 |
| 7 | MQ 事件信封 | envelope 字段 | **无 PII 字段**：`DomainEventEnvelope` 只有 eventId/eventType/aggregateId/tenantId/traceId；payload 是泛型 T | `feige-contracts/.../DomainEventEnvelope.java:20-31` | 无 |
| 8 | MQ 提现事件 payload | `WithdrawalRequested` | **无 PII**：只有 withdrawalId/walletAccountId/amount/payoutBusinessEventId | `feige-money/.../MoneyEventPayloads.java:83-89` | 无 |
| 9 | 全局 log 调用 | — | **未发现**任何 `log.(info|warn|error)` 直接拼接 phone/mobile/wechat/idCard/address/身份证/手机号/微信号/地址 | grep 0 命中 | 无 |
| 10 | IM 私信正文 | 私聊文本（买卖双方可能互发微信号/手机号绕平台） | **仅本地敏感词黑名单扫描**，无 PII 正则提取（手机/微信/QQ 号）；`DirectMessageApplicationService.java:495-498` 命中词才拒 | `feige-social/.../DirectMessageApplicationService.java:495-498` | **P2 / B**：买卖双方在 IM 里互发「加 v 聊聊 138xxxx」即可绕开平台抽佣，这是校园二手品类的已知风险；是否上线前加 PII 正则由 PM 决策（参照闲鱼/转转的「站外引流」检测策略） |
| 11 | 评论正文 | 评论文本 | 同 IM：本地敏感词黑名单；`CommentApplicationService.java:525-537` 命中即拒 | `feige-social/.../CommentApplicationService.java:522` 注释「微信 msg_sec_check 对评论暂不接入」 | P3 / B（评论是公开域，举报折叠兜底；私信风险更高） |
| 12 | `CompensationRequired.detail` 字段 | 补偿工单详情字符串 | 自由文本，**未做 PII 扫描**；由人工补登 | `feige-money/.../MoneyEventPayloads.java:92-100` | P3 / B（人工录入，量小） |

### 3.3 小节

- **日志面干净**：grep 全 main 源没有任何 `log.*` 直接拼 phone/mobile/wechat/idCard/address。日志 pattern（application.yml:450-451）只带 traceId/tenantId/actorId/eventId，不带 PII。
- **脱敏工具链齐**：`PhoneMask`（kernel/text）、`LoginIdentifierMasker`（identity/domain）、`ErrandContactService` 三档视图、`ContentOutletService` 搜索出口脱敏均有测试钉住。
- **唯一缺口是 IM/评论正文的「站外引流 PII 正则」**：现有 `SensitiveWordScanPort` 是词表黑名单，不识别手机号/微信号/QQ 号模式。这是 wave1 W1-03/W1-08 已疑的「IM 正文 PII 检测缺失」，本节确认成立但定为 P2/B（产品策略问题，不是代码 bug）。

---

## 4. 横切面三：硬编码中文与 i18n 绕过

### 4.1 复核命令

```powershell
# 后端是否有 i18n 基础设施
Get-ChildItem server-v2 -Recurse -Filter *.java | Where-Object { $_.FullName -notmatch '\\target\\' } |
  Select-String -Pattern 'MessageSource|LocaleResolver|AcceptHeaderLocale|i18n|MessageSourceAccessor'
# 后端 main 源 ErrorCode.of 中文文案数量
$files = Get-ChildItem server-v2 -Recurse -Filter *.java | Where-Object { $_.FullName -notmatch '\\target\\|\\test\\' }
$hits = 0; foreach ($f in $files) { $m = Select-String -Path $f.FullName -Pattern 'ErrorCode\.\w+\.of\("[^"]*[一-鿿]' -AllMatches; if ($m) { $hits += $m.Count } }; $hits
# 前端 v2 中文直写统计
Get-ChildItem apps/mini-program/src/v2 -Recurse -Include *.vue,*.ts | Select-String -Pattern '[一-鿿]' | Measure-Object
Get-ChildItem apps/admin/src/v2 -Recurse -Include *.vue,*.ts | Select-String -Pattern '[一-鿿]' | Measure-Object
```

### 4.2 硬编码中文分布表（表 3）

| 层 | 位置 | 中文直写量级 | 是否走 i18n | 抽样证据 |
|---|---|---|---|---|
| 后端 | `ErrorCode.of("中文...")` 用户可见错误文案 | **446 文件 / 1990 处**（main 源，排除 test/target） | **否**：全仓 0 处 `MessageSource`/`LocaleResolver`/`AcceptHeaderLocale`/`i18n` | `CommentApplicationService.java:514` `"今日评论数已达上限（" + n + " 条），明天再来吧"`；`DirectMessageApplicationService.java:498` `"消息内容包含敏感词，发送已拦截..."`；`ForumSettingRegistry.java:248` `"未知论坛设置键: " + key` |
| 小程序 v2 | `apps/mini-program/src/v2/**/*.vue|*.ts` | **362/375 文件含中文，12492 行命中** | **否**：无 i18n 库；文案直接写在 template/字符串里 | 抽样见 `apps/mini-program/src/v2/`（F3/F5 切片已逐页审，不重复列 1000 行） |
| 管理后台 v2 | `apps/admin/src/v2/**/*.vue|*.ts` | **180/182 文件含中文，7483 行命中** | **否**：同上 | 抽样见 `apps/admin/src/v2/` |
| 后端 dev profile 注释 | application.yml:462-468 | 硬编码 JWT/AES/HMAC dev 密钥 | 仅 `on-profile: dev`，prod profile 不加载 | application.yml:462 `access-secret: dev-only-access-secret-change-me-32bytes!!` |

### 4.3 小节

- **后端 i18n 基础设施为零**：没有 `MessageSource`、没有 `messages.properties`、没有 `LocaleResolver`。所有错误文案都是 Java 字符串字面量，直接序列化进 JSON 返回前端。
- **前端 v2 中文直写是常态**：557 个文件里 542 个含中文（97%），合计约 2 万行命中。这不是「bug」——产品是面向中国大陆校园的中文单语言应用，没有多语种需求——但意味着：
  1. 未来若要做多语言（留学生/港澳台用户），需要从 0 搭 i18n 层；
  2. 文案改字必须改代码并发版，没有运营自助改文案能力；
  3. 后端错误文案与前端文案是两套真相，改一处另一处不会自动同步（W1 切片已多次观察到「后端说 X、前端说 Y」）。
- **风险定级 P3**：不是安全/资损问题，是整洁度与未来扩展债。是否立项 i18n 由 PM 决策。

---

## 5. findings 明细

（与 `W2-F-findings.csv` 对应；每条带 file:line、复核命令、处置 A/B/C。）

- **W2-F-P2-001** [B] `DirectMessageApplicationService.java:495-498` — IM 正文仅敏感词黑名单，无手机/微信/QQ 号 PII 正则；买卖双方可互发「加 v」绕平台抽佣。建议 PM 决策是否加站外引流正则（参照闲鱼）。
- **W2-F-P2-002** [B] `ForumSettingRegistry.java:178-201` — 12 个业务开关（注册/登录/发帖/评论/私信/签到/二手发布下单/跑腿发布接单/提现）DB 缺省全开；forum_settings 表无行时对应业务默认开放。上线前必须显式 INSERT 关闸行或接受全量开放。（W1-08-F001~F005 已报，本节汇总确认覆盖完整。）
- **W2-F-P2-003** [B] `application.yml:353` + k8s production overlay:18 — ES_ENABLED 缺省 false 时搜索静默降级 MySQL 镜像，召回质量下降但不报错。生产已 patch true，但需监控搜索延迟/空结果率。
- **W2-F-P2-004** [B] `application.yml:287` + k8s base configmap:51 — `FEIGE_V2_IDENTITY_WECHAT_DEFAULT_SCHOOL_ID=1` 缺省 1；若 school_id=1 不存在，微信新客无感建号 404。部署方首部署必须确认该校存在。
- **W2-F-P2-005** [C] k8s production overlay 未覆盖 `WECHAT_PAY_ENABLED`/`TIANQUE_PAY_ENABLED` — base configmap:59/65 留 false，按 base 渲染的生产 Pod 一启动就被能力矩阵拒掉。这是正向 fail-closed，但发布清单必须把「patch ConfigMap 开渠道 + Secret 注入凭据」列为上线前置。
- **W2-F-P3-001** [A] 全仓 0 处 i18n 基础设施（grep `MessageSource|LocaleResolver` = 0）；446 文件 / 1990 处中文 `ErrorCode.of` 文案硬编码。单语言校园产品可接受，未来多语言需从 0 搭建。
- **W2-F-P3-002** [A] 前端 v2 542/557 文件含中文（19975 行命中），无 i18n 库。文案改字需发版。
- **W2-F-P3-003** [A] `CommentApplicationService.java:522` 注释明确「微信 msg_sec_check 对评论暂不接入」——评论只走本地敏感词黑名单。评论是公开域，举报折叠兜底；可接受。
- **W2-F-P3-004** [A] `MoneyEventPayloads.java:92-100` `CompensationRequired.detail` 自由文本无 PII 扫描；人工录入量小，可接受。
- **W2-F-P3-005** [A] dev profile 硬编码 JWT/AES/HMAC 占位密钥（application.yml:462-468），仅 `on-profile: dev` 加载，prod/staging 不读；docker-compose 用 `:?必须配置` 拦截空值。安全。
- **W2-F-P3-006** [A] 测试后门（captcha-required=false / ratelimit.enabled=false）仅在 `@TestPropertySource` 台架内，非 test profile 不可达（W1-09 BACKDOOR-1/2 已闭环）。

## 6. 自检

- 抽 3 条 finding 回读：
  1. `DirectMessageApplicationService.java:495-498` — 已 Read 453-532 行确认。
  2. `ForumSettingRegistry.java:178-201` — 已 Read 全文确认 12 个开关默认值全 1。
  3. `application.yml:246` EVENTS_TRANSPORT=memory — 已 Read 全文确认 prod guard 在 510-513 行硬拒。
- 复核命令全部给出，任何人可一条 PowerShell 复跑。
- 未修改任何业务代码/配置/git 状态（只读）。
