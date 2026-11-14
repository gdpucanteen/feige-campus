# T2 增量复审 · D 组（契约金额）+ E 组（新面）

- 时点：T2 = 2026-11-09 约 16:30（工作树状态，HEAD=104f1fd99）
- 范围：仅审下列文件，未重读全仓；只读，无 git 写操作。
- 交付：本报告 + `T2-DE-findings.csv`（新增缺陷，src_slice=T2-delta）。

---

## D 组 · `packages/api-contract/openapi.yaml`

### D1 · `AdminTimelineItem.fee` / `.price` 是否已改 minor 整数？

**结论：截至 T2 未修，仍是 decimal 数字。**

- `packages/api-contract/openapi.yaml:18357`
  `fee: { type: number, format: decimal, description: 跑腿费用（type=errand 时返回） }`
- `packages/api-contract/openapi.yaml:18359`
  `price: { type: number, format: decimal, description: 商品价格（type=secondhand 时返回） }`

对照同一 schema 块内 `AdminRiderRow.walletAvailableMinor`（`openapi.yaml:18402-18406`）已是
`type: integer, format: int64, minimum: 0` + `currency`（L18407）——即仓库已经走通
`*Minor` 整数风格，唯独管理端时间线这两个金额字段停在 T 时点的 `type:number,format:decimal`，
未迁移。T 时点标记为 `W1-13-money`，T2 复核仍为 decimal。见 findings `T2-DE-001`。

### D2 · 工作树新增端点/字段逐条核对（契约 ↔ 前后端实现）

工作树 diff（HEAD→worktree）新增 5 条 path operation + 一批 schema，逐条核对：

| path | method | 一句话 | 后端实现 | 前端调用 | 结论 |
|---|---|---|---|---|---|
| `/api/v2/auth/mfa/status` | GET | 返回当前账号是否已绑定 MFA（V2 仅 TOTP），出 `MfaStatusView` | `V2IdentityEndpoint`（测试 `V2IdentityEndpointTest.java:215`） | `apps/mini-program/src/v2/services/api/identity.ts` | 已落地 |
| `/api/v2/errand/secondhand-fee` | GET | 二手发起跑腿的"智能估算运费"，出 `SecondhandErrandFeeEstimate` | `V2SecondhandErrandFeeController.java:18`（V164 配套） | `apps/mini-program/src/v2/services/api/trade.ts` | 已落地 |
| `/api/v2/admin/errand/secondhand-pricing` | GET | 管理端读二手跑腿计价三档配置 + revision | `V2AdminErrandConfigController.java:290` | `apps/admin/src/v2/api/admin.ts` | 已落地 |
| `/api/v2/admin/errand/secondhand-pricing` | POST | 管理端写计价配置（`SecondhandErrandPricingRequest`） | 同上 controller | `apps/admin/src/v2/api/admin.ts` | 已落地 |
| `/api/v2/admin/activities/{activityId}/settle` | POST | 活动结算封账（V161），出 `ActivitySettlementResponse` | `V2AdminOperationController.java:826` + `ActivitySettlementApplicationService.java:15`；测试 `V2AdminOperationControllerTest.java:778` | `apps/admin/src/v2/api/admin.ts` | 已落地 |

新增 schema（摘）：`FeedbackOutcome`、`MfaStatusView`、`SecondhandErrandFeeEstimate`、
`PageSkinTokens`、`PageSkinCatalog`、`AdminPageSkinCatalog`、`AdminPageSkinUpdateRequest`、
`AdminUserBanRequest`、`SecondhandErrandPricingTierInput/Request`、
`AdminSecondhandErrandPricingConfig/Tier`、`ActivitySettlementResponse`。

**没有发现"契约先落、实现未跟"的端点**：5 条 operation 全部有 server controller + 对应前端调用。

### D3 · 是否登记进 `schema.d.ts`？

**已重生成、已含新 path/schema。** 在 `packages/api-contract/generated/typescript/schema.d.ts` 命中：
`mfa/status`(L301)、`secondhand-fee`(L4046)、`secondhand-pricing`(L8489)、`settle`(L3343)、
`MfaStatusView`(L10816)、`SecondhandErrandFeeEstimate`(L13189)、`ActivitySettlementResponse`(L16849)、
`AdminUserBanRequest`(L15104)、`PageSkinCatalog`(L9571)。契约-类型已同步，无 D3 缺陷。

---

## E 组 · 新面

### E1 · `server-v2/feige-bootstrap/src/main/resources/application.yml`

**共 523 行内容行，已用 Read 从第 1 行连续读到末行（L523 `show-details: never`），读到末行。**

#### E1-1 `EVENTS_TRANSPORT` 缺省值

- `application.yml:252`：`transport: ${EVENTS_TRANSPORT:memory}`
- **缺省 = `memory`**（不是 rabbit）。注释自承"memory 仅供本地/单机（投递即成功、重启即丢）"。
- 仅 prod 段（L516）通过 `capabilities.enforce` 对 `EVENTS_TRANSPORT!=rabbit` 拒绝启动；
  dev/staging 裸跑不拦截。AGENTS.md 已记 2026-11-01 实测：缺省 memory 时通知/审核结论触达/积分
  全部静默失效且无报错。T2 复核缺省仍是 memory → findings `T2-DE-002`。

#### E1-2 全部 `*enabled*` / feature flag 缺省清单（逐条）

| key | 行 | 缺省 | 性质 |
|---|---|---|---|
| `spring.threads.virtual.enabled` | 14 | true | 合理（虚拟线程） |
| `spring.flyway.enabled` | 39 | true | 合理 |
| `management.endpoint.health.probes.enabled` | 135 | true | 合理 |
| `feige.v2.ratelimit.enabled` | 203 | **true** | 限流总开关默认开（安全方向） |
| `feige.v2.payment.wechat.enabled` | 306 | false | 渠道 fail-closed，安全 |
| `feige.v2.payment.tianque.enabled` | 330 | false | fail-closed，安全 |
| `feige.v2.cache.enabled` | 350 | false | 拒绝式实现（503），安全 |
| `feige.v2.search.enabled` | 359 | false（staging 段 L490 改 ES_ENABLED 默认 true） | 双条件，安全 |
| `feige.v2.search.trust-all` | 363 | false（dev 段 L476 写死 true） | 生产 false，安全 |
| `feige.v2.storage.enabled` | 371 | false | fail-closed，安全 |
| `feige.v2.virus-scan.enabled` | 380 | false | fail-closed，安全 |
| `feige.v2.ai.enabled` | 386 | false | fail-closed，安全 |
| `feige.v2.notification.sms.enabled` | 399 | false | fail-closed，安全 |
| `feige.v2.notification.push.enabled` | 406 | false | fail-closed，安全 |
| `feige.v2.notification.websocket.enabled` | 413 | false | fail-closed，安全 |
| `feige.v2.notification.wechat.enabled` | 419 | false | fail-closed，安全 |
| `feige.v2.release.write-frozen` | 438 | false | 不停写（安全方向） |
| `feige.v2.admin.require-configured` | 165 | **false** | dev/staging fail-open（仅 prod L508 强制 true）→ `T2-DE-004` |
| `feige.v2.trade.funds-mode` | 171 | MATCH_ONLY | 缺省不代收，安全 |

结论：所有外部渠道/能力 flag 缺省都是 false（fail-closed，安全方向）；危险缺省集中在
**EVENTS_TRANSPORT=memory** 与 **admin IP 白名单 require-configured=false** 两处，
二者都只在 prod 段被强制收口，dev/staging 裸跑为 fail-open/静默丢事件。

#### E1-3 凭据/密钥是否被烘焙成缺省

- 生产段所有密钥均为 `${...:}` 空缺省（L25/68/77/195/196/198/199/201/307-314/333-341/…），
  **无生产凭据烘焙**。
- 但 dev 段（`on-profile: dev`，L463）硬编码：
  - L468 `access-secret: dev-only-access-secret-change-me-32bytes!!`
  - L469 `refresh-secret: dev-only-refresh-secret-change-me-32bytes!`
  - L473/474 AES-256 key / phone HMAC key（base64，固定值）
  - L476 `search.trust-all: true`；L480 health `show-details: always`
- 配合 L11 `active: ${SPRING_PROFILE:dev}`——**缺省 profile 就是 dev**。
  任何部署漏设 `SPRING_PROFILE=prod`，即以源码公开的 JWT 密钥签发 token、ES 信任所有证书、
  actuator 详情对外。→ findings `T2-DE-003`。

#### E1-4 连接池/超时/重试

- Hikari：pool 20 / min-idle 2 / connect-timeout 3000ms / validation 1500ms /
  isolation 钉死 `TRANSACTION_READ_COMMITTED`（L37，注释解释 RR 会把幂等重放误判 404）——合理。
- Redis timeout 1500ms；Rabbit confirm-timeout 5s、prefetch 16、concurrency 2-8、manual ACK。
- 出站超时全部 2s 连接 / 5-60s 读、max-retries 2（wechat）；Outbox max-attempts 8、
  资金 job max-attempts 12、结算 max-attempts 12——重试预算有界、耗尽转人工。
- **连接池/超时/重试合理，无异常放宽。**

#### E1-5 是否把 `spring.profiles` 写死成 dev

- L11 `active: ${SPRING_PROFILE:dev}`：**不是写死**（可用环境变量覆盖），但**缺省值 = dev**。
  这与 E1-3 的烘焙 dev 密钥叠加构成"缺省即危险"。

#### E1-6 "缺省即危险"汇总

| key | 行 | 缺省值 | 危害（一句话） |
|---|---|---|---|
| `events.transport` | 252 | `memory` | 裸跑/漏配时事件投递即成功、重启即丢，通知/积分/审核触达静默失效 |
| `spring.profiles.active` | 11 | `dev` | 漏配即进 dev 段，用公开 JWT 密钥签名 + trust-all + 健康详情外泄 |
| dev `jwt.access/refresh-secret` | 468-469 | 硬编码 dev 串 | dev profile 下密钥源码可见，可伪造任意身份 token |
| `admin.require-configured` | 165 | `false` | dev/staging 空表不拒启动，管理端 /admin/** 对全网无 IP 边界 |

---

### E2 · 安全门禁豁免

#### E2-1 `server-v2/v2-spotbugs-excludes.xml`（175 行，读到末行）

- 共 **21 个 `<Match>`**，每个都是「Class 作用域 + 指定 Bug pattern」成对出现。
- 被引用的 Bug pattern 共 6 种：`CT_CONSTRUCTOR_THROW`、`EI_EXPOSE_REP`、`EI_EXPOSE_REP2`、
  `NP_NULL_ON_SOME_PATH`、`NP_NULL_PARAM_DEREF`、`SE_BAD_FIELD`。
- **没有"整条规则全仓豁免"**：不存在 `<Match>` 缺 Class 或 `<Class name=".*"/>` 全包后
  只挂 `<Bug pattern="X"/>` 的写法——每条 Match 都有 Class 约束。
- **但存在 5 处"整包正则豁免某规则"**（非逐类点名）：
  1. L48 `~com\.feige\.v2\..*\$.*Builder` → EI_EXPOSE_REP/2（所有 Builder）
  2. L54 `~com\.feige\.v2\.kernel\..*` → EI_EXPOSE_REP/2（整个 kernel 值对象包）
  3. L68-74 5 个 config 包（identity/content/social/commerce/money 的 `.config.*`）→ EI_EXPOSE_REP/2
  4. L84 `platform.(operation|ai).*` → NP_NULL_ON_SOME_PATH/NP_NULL_PARAM_DEREF
  5. L94 `web.(security|rest|ws).*` → EI_EXPOSE_REP/2
- 每条都带证据台账注释与日期（2026-09-19 / 10-04 / 10-20 / 10-27 / 10-29），且注释明确
  "不写成通配 *.config.*"的意图；但 `kernel.*` 与 `web.(security|rest|ws).*` 仍是整包范围，
  未来这些包内新增可变字段不会被 SpotBugs 捕获。→ findings `T2-DE-005`（P3 观察项）。

#### E2-2 `server-v2/dependency-check-suppressions.xml`（34 行，读到末行）

- 仅 **2 条 suppression**，全部：
  - 带 `until="2026-12-31Z"`（时间有界，约 7 周后到期）；
  - 带 `<notes><![CDATA[...]]></notes>` 复核理由（2026-09-25 reviewed）；
  - `packageUrl` 正则**钉死精确版本**：`kotlin-stdlib@1.9.25`（L18）、
    `prometheus-metrics-*@1.3.10`（L33），升级到新版本即自动解除压制；
  - 各挂单个 `<cve>`（CVE-2020-29582、CVE-2019-3826）。
- **没有压整库/整包**（正则锚定 `^...@版本$`），没有无 until 的长期压制。
- 判定：格式规范、有据、有界、按版本钉死。**无 finding（POS）**。

---

### E3 · `feige-bootstrap/src/test/resources/db/rehearsal/cutover-seed.sql`（10 内容行）

- 全部为合成十六进制 ID（`X'aaaa…aaa1'` / `X'bbbb…bbb1'` / `X'eeee…0001/0002'` / `X'ffff…0001'`），
  `tenant_id=7`，金额为 minor 整数（5000 / 2000 / 3000，币种 CNY），自洽
  （余额 3000 = TOP_UP 5000 − PURCHASE 2000）。
- `channel='VIRTUAL'`、`out_trade_no='V2CUTOVERREHEARSAL0001'`、
  `idempotency_key='idem-cutover-rehearsal-1'`——明显演练标识。
- **无硬编码真实租户/账号/手机号/邮箱/密码**，金额走 minor（与 MoneyMinor 一致）。
- 文件位于 `src/test/resources/db/rehearsal/`，仅排练夹具；若被误灌进非演练库，VIRTUAL 渠道与
  `V2CUTOVERREHEARSAL` 前缀可识别，但仍建议部署清单确认 rehearsal seed 不进 prod Flyway 位置。
- **无新增 finding（POS）**。

---

### E4 · 低代码渲染组件（5 个文件）

按"金额/越权/失败态/幂等/测试质量"同口径审：

- **`LowcodeFormInput.vue`（116 行）**
  - 金额：无金额语义，通用 text/number 输入。`type=number` 仅切 `<input type="number">`
    （L68），`onInput` 原样上抛字符串（L97-102）。**无 min/max/maxlength，无数值化/边界截断**。
    若被运营配置为金额字段，客户端不做 minor 化、不设上限，全靠服务端 DTO 校验。
    → findings `T2-DE-006`（P3）。
  - 越权：组件不接触租户/校区 ID。
  - 失败态：纯受控输入，无提交/网络态。
- **`LowcodeAddressPicker.vue`（142 行）**
  - 越权：`onPick` 原样 `emit('change', option.value, option.label)`（L147）；options 来自
    页面静态配置，组件零后端依赖（L26），不注入任何受信 ID。若某页面把校区/租户 ID 当作
    `option.value` 提交，该值在 formState 中可被客户端任意改写——服务端必须按可信身份上下文
    重定 scope，不得信任提交值。→ findings `T2-DE-007`（P3 契约提示，非组件 bug）。
  - 失败态/空选项：`options` 默认 `[]`（L54），`selectedLabel` 用 `options[...]?.label`
    可选链（L82），`onPick` 有 `if (option)` 守卫（L145），空选项不崩。
- **测试质量（3 个 spec）**
  - `LowcodeFormInput.spec.ts`（90 行）：mount 真断言——input/textarea 类型、值透传、
    `emitted('input')` toEqual、style 字符串包含，非 snapshot 空跑。
  - `lowcode-input-surface.spec.ts`（34 行）：源码级门禁（readFileSync .vue 源），断言
    `@input="onInput"` 绑定存在、缺省回退 `var(--feige-field-bg)`、`not.toContain('surface-muted')`，
    是有意义的静态护栏，非空跑。
  - `lowcode-core-components.spec.ts`（187 行）：跨 7 个组件 mount 真断言（事件上抛、类名、
    样式注入、未知 icon 空字形）。
  - **三个 spec 均为真断言，无"snapshot 空跑"，测试质量合格（POS）。**

---

## 本轮结论速览

- D1：fee/price **未修**，仍 decimal（T2-DE-001，P2）。
- D2/D3：5 个新端点前后端齐全、schema.d.ts 已同步，无契约悬空。
- E1：application.yml 共 523 行已读到末行；EVENTS_TRANSPORT 缺省 **memory**；危险缺省集中在
  memory 传输、缺省 dev profile + 烘焙 dev 密钥、admin 白名单 fail-open（T2-DE-002/003/004）。
- E2：SpotBugs **无全仓整规则豁免**，但有 5 处整包正则（T2-DE-005，P3）；dependency-check
  两条 suppression 有 until/有据/按版本钉死，合规。
- E3：rehearsal seed 全合成 minor 金额、无真实账号，POS。
- E4：number 输入无边界（T2-DE-006）、地址选择器回传值可伪造 scope（T2-DE-007，均 P3）；
  三个 spec 真断言，质量合格。
