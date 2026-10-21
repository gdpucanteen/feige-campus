# 穷尽 Bug 猎杀 · 安全面（只读）

- 日期：2026-10-22（任务 task-42）
- 基线：`HEAD=776d0ac4`（含并行会话已提交的 R-14/R-15/identity 拆分）+ 当前工作树；工作树另有 4 个并行 WIP 文件（`server-v2/.../db/commerce/JooqSecondhand*Repository*.java` 及其测试），**本报告未采信/未修改它们**。
- 方式：纯静态只读审查（server-v2 / docker-v2 / k8s-v2 / apps / packages / .github）。未跑 mvn、未跑测试、未改任何源码/配置、未 git。
- 限制：无 staging/生产运行时；依赖 CVE 只做证据交叉（未重跑 `pnpm audit`/OWASP）。带“疑似/待证实”的条目已显式标注，置信度不足的结论不作为阻断依据。

## 0. 结论速览

| 级别 | 数量 | 编号 |
|---|---|---|
| **P0** | **1** | SEC-P0-1 |
| **P1** | **3** | SEC-P1-1 ~ SEC-P1-3 |
| P2 | 10 | SEC-P2-1 ~ SEC-P2-10 |
| 已核实健康面 | 10 项 | 见 §5 |

最高优先：**公开退款接口可退已放款/已结算的二手担保单，从租户担保池出款**（越权 + 资损，契约对 STUDENT 开放）。

---

## 1. P0

### SEC-P0-1 公开退款接口可退"已放款/已结算"的担保订单（越权 + 资损）
- **位置**
  - `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/money/V2PaymentController.java:139-153`（`POST /api/v2/payments/{id}/refund`）
  - `server-v2/feige-money/src/main/java/com/feige/v2/money/application/RefundApplicationService.java:133-145`（只校验 `holdsFunds()`）、`:186-193`（只校验 remainingRefundable；`fundingId = order.payeeAccountId()`）
  - `server-v2/feige-money/src/main/java/com/feige/v2/money/domain/payment/PaymentState.java:31-34`（`holdsFunds = PAID || REFUNDED_PARTIAL`）
  - `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/commerce/V2SecondhandOrderController.java:325-344`（`/complete` → `TradeApplicationService#releaseEscrow`，`TradeApplicationService.java:388`）
  - 契约 `packages/api-contract/openapi.yaml`：`createRefund` 的 `x-roles: [STUDENT, SCHOOL_ADMIN, PLATFORM_ADMIN, FINANCE_OPERATOR]`
- **触发条件**：买家完成二手支付 → 确认收货后卖家已放款（`/complete` 只推进商单结算，不改 money 的 `PaymentOrder` 状态）→ 买家（或任何持该支付单归属人令牌者）调用 `POST /payments/{id}/refund`，金额 ≤ remainingRefundable。
- **影响**：退款资金来源取 `order.payeeAccountId()` = 租户 `PLATFORM_ESCROW` 担保池（pooled escrow）；卖家已拿到钱，再从池中退买家 → **双付 / 用其他订单托管资金垫付**。属于公开契约端点，前端不展示不构成防护。
- **置信度**：确定（代码路径静态可证；与 10-22 审查报告 P0-B 同一事实，本报告在 HEAD 上复核仍存在）。
- **修法**：公开退款只允许 `bizType = TOP_UP`（或显式白名单）；担保业务退款只能走商单退款状态机并校验商单可退态/在途工单；退款来源使用逐单 escrow 子账，禁止从 pooled escrow 扣；加“已放款单调用公开退款必须 4xx”的真库回归。

---

## 2. P1

### SEC-P1-1 管理端资金强动作没有 MFA，且"审批号"只校验非空（可伪造 UUID）
- **位置**
  - `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOrderController.java:113-200`（`actOnOrder`：`FORCE_REFUND/FORCE_RELEASE_ESCROW/FORCE_COMPLETE/CLOSE` 等）、`:135-147`（`OrderActionRequest` **无 otpCode 字段**）、`:474-488`（`requireApproval` 只判 `approvalId != null`，不查审批单）
  - `server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminWithdrawalController.java:70-104`（`complete/reject`：`moneyOperator` 角色闸 + `reason`，**无 OTP/审批**；`WithdrawalActionRequest` 只有 reason）
  - 领域侧同样只校验文本非空：`server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandServiceSupport.java:401-404`、`SecondhandOrderService.java:758-761`
- **触发条件**：持有 FINANCE_OPERATOR / SCHOOL_ADMIN / PLATFORM_ADMIN 令牌的会话（或被盗令牌）直接调用强制退款/放款/完成提现；`approvalId` 可填任意 UUID，服务端没有审批事实表校验。
- **影响**：伪造审批引用即可执行资金强制动作；与发布清单“高风险动作未绑定 TOTP 即 403”的口径不一致。`AdminMfaService` 已存在且被身份/认证/MFA 动作使用，但资金控制器没有调用点。
- **置信度**：确定（请求 DTO 无 otp 字段、服务端无审批单查询）。
- **修法**：所有资金强制动作接 `AdminMfaService.requireSecondFactor(HighRiskAction.FORCED_REFUND/…)`；审批号必须落库并校验存在/状态/金额/对象/操作者；拒绝路径落 DENIED 审计。

### SEC-P1-2 跨校 `viewScope` 被用于管理**写**路径（授权混淆）
- **位置**
  - `server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/StudentVerificationApplicationService.java:256-277`（`changePolicy`：`schoolAdministrator` 角色闸 + MFA 后 `requireViewScope(admin, cmd.schoolId())`，未校验操作者在目标校的管理员 membership）
  - `server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/TenantApplicationService.java:334-339`（`viewScope` = 该账号所有 `contributesToViewScope()` 的 membership schoolId）
  - `server-v2/feige-content/src/main/java/com/feige/v2/content/application/ContentApplicationService.java:1016-1021`（`requireGovernanceTenant`：`tenantId != ctx.tenantId() && viewScopeAllowed(tenantId)` 即放行治理写：删除/置顶/隐藏/审核）
  - 对照：`V2AdminCampusController.java:70-88` 的跨校 PUT 有 `CampusAdminService.java:107-124` 二次限制（非平台只能本校 policy-only），**未受影响**
- **触发条件**：用户同时持 A 校 SCHOOL_ADMIN 与 B 校学生 membership（B 在 `viewScope`）；用 B 校令牌（active tenant=B）或 A 校令牌携带跨校视图时，修改 B 校准入策略 / 审核 B 校学生认证 / 处置 B 校内容（MFA 仍需要，但不构成授权隔离）。
- **影响**：跨租户管理写入；A 校管理员可影响 B 校准入与内容治理。
- **置信度**：确定（静态路径；MFA 不阻止合法持钥者的越权）。
- **修法**：`viewScope` 只用于读；写路径必须要求“目标校 membership 角色满足”或平台管理员（`PLATFORM_SCOPE`）；`changePolicy`/`requireGovernanceTenant` 增加目标校 membership 角色判定并补反例测试。

### SEC-P1-3 私信 send 缺租户一致性检查 + WebSocket 帧通道绕过限流/冻结
- **位置**
  - `server-v2/feige-social/src/main/java/com/feige/v2/social/application/DirectMessageApplicationService.java:395-402`（`sendIn`：只校验参与者，未 `requireSameTenant(conversation.tenantId())`，随后 `send(ctx, 对方)` 按 `ctx.tenantId` 重新 `open` 会话）、对照 `:421-427` 与 `:445-450`（markRead/revoke 有租户闸）、`:158-186`（`openInTx` 按当前租户重建会话）
  - `server-v2/feige-web/src/main/java/com/feige/v2/web/ws/ChatWebSocketHandler.java:104-135`（握手时把 `ActiveTenant` 缓存进会话属性）、`:194-224`（每帧用缓存 tenant，不重查账号/封禁/租户/会话吊销）、`:249-256`（`SocialCommandContext` 由缓存 tenant 构造）
- **触发条件**：① 切校用户携带旧校 `conversationId` + 新校令牌调用 REST send；请求会话与写入落点解耦（取决于对方是否属于新校，可能是不同会话/错误租户语义）。② 被封禁/撤权的账号用已建立 WS 长连接继续 `chat.send`；WS 帧不经过 `dm-send` 限流与写冻结闸门。
- **影响**：与读/撤回的租户闸不一致（数据落点语义漂移）；封禁不能即时切断已建立长连接；WS 成为限流/停写旁路。
- **置信度**：确定（静态）；“封禁后仍可发”取决于封禁是否只靠登录态拦截——WS 每帧确实没有账号状态复验。
- **修法**：`sendIn` 补 `requireSameTenant(conversation.tenantId())` 并明确“请求会话即落点”；WS 每帧（或定期）重新校验账号状态/租户/会话吊销，吊销即关闭连接；帧发送接入同一 `dm-send` 限流与写闸门。

---

## 3. P2

### SEC-P2-1 限流匹配用原始 URI + 新写入口未挂规则（可绕过）
- **位置**：`server-v2/feige-web/src/main/java/com/feige/v2/web/security/V2RateLimitFilter.java:89`（`match(rules, request.getRequestURI())`）、`:140-146`（`startsWith/equals`，无路径规范化）；`server-v2/feige-bootstrap/src/main/resources/application.yml` 的 `rules:` 行（无 `/api/v2/auth/register`）。
- **触发/影响**：矩阵参数/百分号编码/尾斜杠等变体使限流规则不命中（登录/captcha/auth-recovery 均可绕过，`...;x` 或 `%6C` 形态）；`register` 完全没有应用层限流（nginx 回落到通用 30r/s）→ 批量注册/枚举。**置信度：确定**（代码直读；路径变体已在前轮审计中实测过同类 bypass）。**修法**：限流前用与细闸相同的 `canonicalize` 规范化路径；给 register 挂 `auth-register`/低容量档；补路径变体测试。
- 说明：nginx 的 `v2_login_limit` 是第二道，但应用层 profile 内的路径变体（nginx 不识别 `;x` 也可能落到通用 location）会绕过“5r/m 慢速档”的设计。

### SEC-P2-2 Admin IP 白名单运行期 fail-open + 可删最后一条
- **位置**：`server-v2/feige-web/src/main/java/com/feige/v2/web/security/CachingAdminIpWhitelistMatcher.java:70-73`（读库失败且无缓存 → `Matcher.EMPTY` 恒放行）；`AdminIpWhitelistProperties.Matcher.allows`（空集合恒 true）；`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminSecurityController.java:161-177`（删除单条无“至少保留一条”保护，删除后 5s 内生效）；启动校验只覆盖装配期（`server-v2/feige-bootstrap/.../security/AdminIpWhitelistStartupCheck`）。
- **触发/影响**：prod 启动后有白名单；运行期 DB 抖动使 matcher 无缓存时放行全部管理端请求；或运维/攻击者用合法平台令牌删光条目 → 5s 后管理端对全网开放，直到重启才被启动校验拦住。**置信度：确定（fail-open 语义代码可证；删除后放行为设计行为）**。**修法**：require-configured=true 时运行期读失败也要 fail-closed（沿用最后一次缓存或直接 403）；删除接口在仅剩 1 条时返回 409；把“空表/读失败=拒绝”做成运行期判据并补测试。

### SEC-P2-3 管理端前端权限判断 fail-open（UI 面泄露）
- **位置**：`apps/admin/src/v2/shared/permissions.ts:71-74`（`if (!loaded.value) return true`）。
- **触发/影响**：权限加载中/接口失败/未登录竞态时所有受控按钮与菜单可见；后端细闸仍会 403，但低权限或未授权账号可看到功能面、触发误操作入口、暴露页面/字段结构。**置信度：确定**。**修法**：未加载时默认隐藏（`return false`）并显示加载态；权限加载失败显式错误；补 UI 单元测试。

### SEC-P2-4 管理端 refreshToken 存 localStorage 且管理站无 CSP（XSS → 长期接管）
- **位置**：`apps/admin/src/v2/api/session.ts:36-41`（`refreshToken` → `localStorage`）；`apps/admin/index.html`（无任何 CSP/安全头 meta）；管理站当前不在 docker-v2/nginx 拓扑（无静态 server 配置），部署侧需补 CSP。
- **触发/影响**：任一 XSS/恶意依赖/浏览器扩展可读 `localStorage` 刷新令牌；access token 短（15m）但 refresh 长效 → 账号持久接管（平台管理员场景等同全平台沦陷）。**置信度：确定（存储位置）；利用需 XSS 前提**。**修法**：refresh 改 HttpOnly+Secure+SameSite Cookie（或至少 sessionStorage），admin 静态站下发 CSP（Report-Only → enforce）并限制 `connect-src`。

### SEC-P2-5 安全策略值解析 fail-open（拼错/不可识别值静默关闭安全开关）
- **位置**：`server-v2/feige-identity/src/main/java/com/feige/v2/identity/domain/SecurityPolicyDefaults.java:98-104`（`bool()`：非“true”一律 false）；`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminSecurityController.java:111-134`（策略写入只做 key 白名单，无值域校验）。
- **触发/影响**：平台管理员把 `alert_on_new_device` 填成 `"yes"/"1"/"TRUE "`（含空格已 trim）以外的拼写 → 解析为 false，新设备/新 IP 告警被**静默关闭**；`login_max_failed_attempts` 等有 clamp，但布尔告警开关没有。**置信度：确定（解析语义）**。**修法**：写入时按 key 做值域校验（true/false、数值范围）并 400；解析失败按默认 true（安全侧）或拒绝启动；补策略写入反例测试。

### SEC-P2-6 自定义角色管理/指派无 MFA（有防越权、无二次确认）
- **位置**：`server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/AdminPermissionService.java:333-341`（`assignRole`：`requireNoEscalation` 防“授出超过自己”的键，但没有 `adminMfa`）；`:220-243`（`createRole` 同样无 MFA）；`AdminPermissionService.java:53,137,172,419`（30s 本副本缓存 + invalidate）。
- **触发/影响**：被盗的校级管理员会话可给同校任意账号（含马甲）授予自己全部校管能力、创建/修改自定义角色，无 TOTP 二次确认；审计可追溯但不能阻断。**置信度：确定（代码路径）**。**修法**：`roles.manage/roles.assign` 纳入 `AdminMfaService` 高风险动作；角色/指派变更强制 step-up；跨副本撤权用事件/短 TTL 失效。

### SEC-P2-7 权限缓存跨副本最多 30s 陈旧（撤权延迟）
- **位置**：`AdminPermissionService.java:53`（`CACHE_TTL = 30s`）、`:137-150`（读缓存）、`:172-180`（`invalidate` 只清本副本）。
- **触发/影响**：多副本部署时在副本 A 撤销自定义角色/解除指派，副本 B 的 `effectivePermissions` 仍缓存最多 30s → 被撤权账号可继续通过细闸；与“撤权即生效”的期望有窗口。**置信度：确定（实现）；影响窗口 30s**。**修法**：角色变更发跨副本失效（事件/Redis pub/sub）或把缓存 TTL 降到秒级；文档明确这一窗口。

### SEC-P2-8 登录安全日志仍向校级管理员下发设备指纹/UA/设备 ID
- **位置**：`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminSecurityController.java:184-196`（`LoginLogView` 含 `deviceId/deviceFingerprint/userAgent`）；写入侧 `SessionAuthService.java:263-266` 已对 `identifier` 脱敏（`LoginIdentifierMasker`）。
- **触发/影响**：identifier 已脱敏，但设备指纹+UA 可稳定关联到个人（尤其结合校区）；校级管理员可见本校全部登录设备指纹。属 PII 最小化缺口而非可利用漏洞。**置信度：确定**。**修法**：设备指纹只显示哈希前缀/风险标签；UA 截断；按权限键再细分（如仅平台安全岗可见原始值）。
- 备注：`security.login-logs` 键仍在 `SCHOOL_ADMIN_KEYS` 内（`AdminPermissionCatalog` 仅把 `security.policy/ip-whitelist` 从校级集合排除），且控制器按 `actor.tenantId()` 收窄本校——即**校级管理员确实能看到本校全部设备指纹/UA**；这是产品口径问题（是否应下放到校管），非后端越权。

### SEC-P2-9 依赖供应链（仅记录，不修）
- **证据**：`audit-evidence/20261022-pre-launch-audit/pnpm-audit-20261022.txt` = **18 vulnerabilities（2 critical / 8 high / 7 moderate / 1 low）**；critical `proxy-addr` IP-spoof 在 `webpack-dev-server` dev 链（`apps/mini-program` 开发依赖路径）。后端 R-33 已通过 overrides 修复 critical 并给 CI 加 audit。
- **影响**：生产 runtime 依赖未发现 critical 直达；开发/构建链漏洞可影响开发机与 CI 供应链。**置信度：证据文件（未重跑命令）**。**修法**：CI audit 对 prod 依赖 fail-closed（dev-only 显式豁免白名单）；定期升级 Taro/webpack-dev-server；锁文件冻结。

### SEC-P2-10 k8s 生产回调 Ingress 的 `whitelist-source-range` 仍是占位符（边缘白名单可能被忽略）
- **位置**：`k8s-v2/overlays/production/callbacks-ingress.yaml:26`（`"REPLACE_ME_PAYMENT_CALLBACK_CIDRS"`）。
- **触发/影响**：ingress-nginx 对非法 CIDR 注解的处理需实测：若按“解析失败忽略注解”处理，则生产边缘回调白名单实际不生效（fail-open），只剩应用层 `CallbackIpAllowlistFilter`（应用层为空=全部 403，属 fail-closed；但若应用层已配置真实 CIDR 而 ingress 占位符未替换，边缘少一道）。**置信度：疑似/待证实**（需在集群实测非法注解的行为；仓库内无法证明）。**修法**：把占位符替换纳入部署门禁 fail-closed；入口用真实 CIDR，且与应用层 `PAYMENT_CALLBACK_IPS` 同源校验；部署后实测白名单外来源 403。

---

## 4. 已核对的其他疑点（当前判定：非缺陷或已有缓解）

1. **管理端路由细闸覆盖**：`AdminPermissionInterceptor` 注册表已覆盖新拆分的 admin 控制器路径（含 `/ad-slots**`、`/security/**`、`/errand/**`、`/secondhand/**`、`/settings/**` 等）；粗闸 `V2AdminRequests` 与细闸组合未见未登记管理路由（静态枚举）。
2. **`V2AdminCampusController` 跨校写**：`requireSchoolInScope` 后领域还有 `CampusAdminService.java:107-124` 限制（非平台只允许本校 policy-only），**不是** P1-2 同类漏洞。
3. **自定义角色授权不可越权**：`requireNoEscalation` 用操作者有效权限集比较，校级管理员无法授予 `security.policy/ip-whitelist`（catalog 已把这两个键从 `SCHOOL_ADMIN_KEYS` 排除）；成员角色授予（`TenantApplicationService.updateMembershipRole`）只允许 STudent 给校级、管理角色必须平台管理员 + MFA。
4. **JWT/会话**：`TenantApplicationService.authenticate` 校验验签、撤销清单、账号/凭据版本、设备会话、membership/tenantVersion（`TenantApplicationService.java:91-130`），未发现令牌旁路。
5. **注入**：全仓无 `DSL.sql/plainSQL/拼接 SQL/命令执行` 的用户输入 sink（jOOQ 参数化；`DSL.table(name(...))` 均为静态表名）。
6. **SSRF**：未发现由请求参数驱动的外部 HTTP 目标（外部能力端点来自启动配置；AI/推送/短信网关均为运维注入）。
7. **前端 XSS**：`apps/**` 无 `v-html/innerHTML/dangerouslySetInnerHTML/eval`（仅测试里 `innerHTML=''` 清理）。
8. **CSRF/CORS**：无 Cookie 会话（Bearer），`.csrf disable/.cors disable` 与无凭据 Cookie 一致；WS `allowedOrigins("*")` 依赖子协议令牌，攻击页拿不到令牌。
9. **SSE/WS 资源上限**：`AdminReviewNotificationHub.java:49-90`（每租户 64/每管理员 5，429）；`ChatWebSocketHandler.java:72,116-119`（每用户 3 连接）。
10. **登录审计脱敏**：`SessionAuthService.java:263-266,286-296,332`（identifier 手机/邮箱脱敏后写库/告警）。

## 5. 未验证（不得当作已通过）
- 上述 P0/P1 的**运行时复现**（本轮只读静态审查；资金 P0 建议用隔离 DB + 沙箱渠道回调做真库用例）。
- k8s 真实集群：PSS/NetworkPolicy 实际生效、ingress 非法 CIDR 行为（SEC-P2-10）、TLS/证书链。
- 生产依赖 CVE 实时状态（只引用 10-22 证据文件，未重跑 `pnpm audit`/OWASP）。
- 所有漏洞的实际可利用性均按“静态可证”给置信度；标注“疑似/待证实”的条目需运行时/环境证据才能升级。

---
**只读声明**：本轮未修改任何源码/测试/配置，未执行 git 写操作，未触碰并行 WIP 的 `JooqSecondhand*Repository*.java`。
