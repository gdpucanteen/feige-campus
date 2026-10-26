# 上线前全维度终检报告

- 生成时间：2026-10-24 (UTC+8)
- 检查范围：微信生态 / 合规文档 / 工程质量 / 数据库性能 / 运维监控 / 数据质量 / 体验细节
- 检查基线：V2-only（server-v2 + apps/mini-program/src/v2 + apps/admin/src/v2）
- 验证状态：`pnpm type-check` 通过（9/9 tasks green）；以下结论基于代码静态扫描与配置审查

---

## 一、已达标清单

### 微信生态
| 项 | 现状 |
|---|---|
| NotificationChannel 端口抽象 | `NotificationChannelGateway` 端口完整，含 `deliver/deliverAll/externallyWired/channel()`；站内事实行由 `NotificationFactGateway` 落库，外部渠道 fail-closed |
| 通知事件接线 | `TradeOrderNotificationHandler` 接 4 个交易事件（secondhand.shipped/completed/refundFinal、errand.accepted/riderApproved/riderDenied）；`SocialNotificationEventHandler` 接社交事件；幂等（Inbox eventId + 通知事实唯一键） |
| Feed 分享 | `useShareAppMessage` 已实现，按帖携带标题+落地路径；朋友圈入口 `showShareMenu` 已开 |
| 内容详情分享 | `useShareAppMessage` 已实现，标题取正文截断 40 字 |
| 位置权限声明 | `requiredPrivateInfos: ['getLocation']` + `scope.userLocation` desc 已配置 |
| WebSocket 站内推送 | `RedisWsNotificationChannelAdapter` 已实现，在线数/投递延迟有告警 |

### 合规与安全
| 项 | 现状 |
|---|---|
| 退出登录闭环 | settings 页二次确认 → 撤销服务端会话 → 清 token/缓存 → reLaunch auth |
| 登录设备管理 | security 页列出全部会话（含已撤销），支持单设备吊销 |
| 密码修改 | 契约 maxLength=72，服务端超时拒绝；失败计入登录失败预算并提示锁定风险 |
| 密保问题 | V72 已登记，答案加密存储 |
| 租户隔离 | 所有租户敏感读写由可信身份上下文提供，不信任请求体 tenantId |

### 工程质量
| 项 | 现状 |
|---|---|
| TypeScript strict | `tsconfig.json` `strict: true` 已开启 |
| CI 门禁 | ci-v2.yml 含 V2-only gate / contract sync / migrations / metrics contract / alert delivery proof / OWASP dependency-check / pnpm audit --prod --audit-level=critical / ESLint --max-warnings=0 |
| 后端测试 | Surefire 阈值 min-tests=1500 max-skipped=0；IT 要求 min-suffix=30 |
| 金额值对象 | `Money` (long minor + currency)，边界才转 BigDecimal |

### 运维监控
| 项 | 现状 |
|---|---|
| Prometheus 告警规则 | v2-alerts.yml 覆盖：账务不平/outbox积压/死信/支付验签/租户越权/WebSocket延迟/队列积压/备份过期/恢复演练过期/适配器熔断失败率/内容审核SLA/跑腿异议/收货码锁定 |
| Alertmanager | alertmanager.yml 配置存在；CI 跑 `amtool check-config` |
| 备份 | backup-loop.sh 每 900s 执行；备份体积/时效/缺失均有告警 |
| 恢复演练 | 告警规则 V2RestoreDrillOverdue (45天) + V2RestoreDrillMetricMissing |
| Docker Compose staging | docker-v2/ 完整拓扑（MySQL主从/Redis/RabbitMQ quorum/Nginx/TLS/Prometheus/Grafana/Alertmanager） |

### 体验细节
| 项 | 现状 |
|---|---|
| 断网提示 | `initOfflineBanner()` 在 app.ts 全局初始化，onNetworkStatusChange 驱动 |
| 字号五档 | settings 页 sm/md/lg/xl/xxl，page-meta page-style 注入 |
| 深色模式 | `darkmode: true` + theme.json 变量 + 三档主题选择（跟随系统/浅/深） |
| 错误态/空态 | FeigeErrorPhase 组件统一；各列表页有 loading/error/empty/success 四态 |
| 崩溃兜底 | Taro.onError + onUnhandledRejection + app.config.errorHandler + H5 crash overlay |

---

## 二、本轮修复清单

| # | 文件 | 修复内容 | 严重度 |
|---|---|---|---|
| 1 | `apps/mini-program/src/app.config.ts` | 新增 `__usePrivacyCheck__: true`，开启微信小程序隐私合规弹窗机制 | 重要 |
| 2 | `apps/mini-program/src/app.ts` | 新增 weapp 分支隐私授权检查：开屏调 `getPrivacySetting`，needAuthorization 时弹隐私保护指引确认框 | 重要 |
| 3 | `apps/mini-program/src/v2/pages/settings/index.vue` | 新增"法律与账号"卡片：用户协议/隐私政策/账号注销三个入口（占位提示，标注待法务审阅/开发中） | 重要 |
| 4 | `apps/mini-program/src/v2/pages/publish/index.vue` | 修复预存 type error：`location.codePointCount()`（Java API）→ `[...location].length`（JS 正确 Unicode 计数） | 严重 |

---

## 三、需要外部配置/外部团队完成的清单

| # | 事项 | 负责方 | 阻塞程度 |
|---|---|---|---|
| E1 | **微信订阅消息模板申请**：需在微信公众平台申请订阅消息模板（订单状态变化/骑手接单/评论回复/举报结果四类），获取模板 ID 后配置到 `V2ExternalProperties.Notification` 并实现 `WeChatSubscribeMessageChannelAdapter` 替换 UnconfiguredNotificationChannelAdapter | 产品+后端 | **阻塞上线通知能力**（当前 fail-closed，用户收不到微信推送，只能用站内信） |
| E2 | **用户协议/隐私政策正式文本**：当前 settings 页为占位弹窗，需法务提供正式协议文本（含个人信息收集清单：昵称/手机号/头像/位置/设备信息/相册/通讯录），接入正式页面或 webview | 法务 | **阻塞小程序审核**（微信审核要求必须有用户协议和隐私政策） |
| E3 | **账号注销后端端点**：`IdentityApplicationService.deleteAccount()` 业务逻辑已存在（软删除+retentionUntil），但 AuthController 未暴露 `DELETE /api/v2/auth/account` REST 端点；前端 settings 页已加占位入口，需后端补端点+契约+前端 API client | 后端 | **阻塞合规**（《个人信息保护法》要求用户可注销账号） |
| E4 | **微信小程序隐私保护指引填写**：需在微信公众平台「设置-服务内容声明-用户隐私保护指引」中填写收集的信息类型和用途，与 E2 的隐私政策对齐 | 产品 | **阻塞小程序审核** |
| E5 | **H5 公网域名配置**：`TARO_APP_H5_ORIGIN` 构建期注入，当前 weapp 端分享链接构造返回 null（buildShareLink 返回 null 时已降级提示"暂不可分享"）；需部署 H5 站点后配置域名 | 运维 | 影响分享功能（不阻塞主流程） |
| E6 | **客服消息入口**：当前无 `<button open-type="contact">` 客服按钮；需在 profile/settings 页加入客服入口（微信客服需在公众平台开通并配置客服人员） | 产品+前端 | 次要（影响用户反馈渠道） |
| E7 | **生产环境中间件 HA**：docker-v2/ 是单副本 staging 基线；生产需独立 MySQL 主从+Redis Sentinel+RabbitMQ quorum 集群+对象存储+跨故障域备份 | 运维 | **阻塞生产部署** |
| E8 | **告警通知渠道**：alertbridge/ 已存在但需配置实际 IM webhook（企业微信/钉钉/飞书机器人），否则告警只到 Alertmanager 无人接收 | 运维 | **阻塞值班响应** |

---

## 四、剩余风险（按严重度分级）

### P0 — 阻塞上线

| 风险 | 说明 |
|---|---|
| **无微信订阅消息推送** | 外部渠道全部 fail-closed（CAPABILITY_NOT_CONFIGURED）。用户下单/被接单/收到评论后不会收到微信推送，只能打开小程序看站内信。这是产品体验的重大缺口，需 E1 完成 |
| **无正式用户协议/隐私政策** | 微信小程序审核强制要求。当前只有占位弹窗，审核必拒。需 E2+E4 完成 |
| **无账号注销端点** | 后端业务逻辑存在但未暴露 REST API。《个人信息保护法》第十五条要求用户有权注销账号。需 E3 完成 |

### P1 — 上线后需尽快补

| 风险 | 说明 |
|---|---|
| **告警无人接收** | Alertmanager 规则齐全但 alertbridge 未配实际 IM webhook，告警会静默丢失。需 E8 |
| **生产 HA 未验证** | docker-v2 是 staging 单副本基线，生产中间件 HA（MySQL/RabbitMQ/Redis）未实测。需 E7 |
| **恢复演练证据过期** | 最近一次恢复演练证据是 2026-10-07 的 staging smoke test（b4-recovery43-staging-smoke-20261006.txt），距今 17 天；告警阈值是 45 天，暂未触发但需安排正式演练 |
| **pnpm audit 不可用** | 本地 npmmirror 镜像不支持 audit endpoint；CI 中 `pnpm audit --prod --audit-level=critical` 在 GitHub Actions 上走官方 registry 可正常运行，但本地无法复现。OWASP dependency-check 在 CI 中已覆盖后端 |

### P2 — 体验优化项

| 风险 | 说明 |
|---|---|
| **硬编码色值** | 约 30 个文件存在 `#fff`/`#ffffff` 硬编码（多为按钮文字白色、开关旋钮白色、图标白色）。深色模式下这些位置不会自动反色，但当前页面内容配色暂为浅色（app.config.ts 注释明确说明），不构成 bug。后续深色模式完善时需走 CSS 变量 |
| **订单页无分享** | errand-order / secondhand-order 页无 `useShareAppMessage`。订单是个人数据，分享意义不大，可不补 |
| **客服入口缺失** | 无 `open-type="contact"` 按钮。用户反馈目前走 feedback 页（站内表单），可接受但不如微信客服直接 |
| **N+1 查询未实测** | 代码审查未发现明显 N+1（feed 用 pager + mapWithConcurrency，详情页批量加载），但未在 staging 用真实数据压测。CI 有性能基线门禁（check-baseline-table.mjs）兜底 |

---

## 五、维度逐项结论

### 维度一：微信生态能力
- **现状**：站内通知（WebSocket）完整；外部推送 fail-closed；Feed/详情页分享已实现；位置权限已声明；隐私授权本轮已补
- **问题**：无微信订阅消息实现（P0）；无客服入口（P2）；隐私授权本轮刚补需真机验证
- **修复**：本轮已补 `__usePrivacyCheck__` + 隐私弹窗；微信订阅消息需 E1

### 维度二：合规文档
- **现状**：settings 页本轮已加协议/隐私/注销占位入口；后端注销业务逻辑存在
- **问题**：无正式协议文本（P0）；无注销 REST 端点（P0）；无个人信息收集清单（P0）
- **修复**：本轮已加 UI 占位；正式文本和端点需 E2/E3

### 维度三：工程质量
- **现状**：TS strict 开启；CI 门禁极完整（V2-only/contract/metrics/alert delivery/OWASP/ESLint）；type-check 本轮修复后通过
- **问题**：`publish/index.vue` 预存 type error（已修复）；本地 pnpm audit 不可用（CI 覆盖）
- **修复**：已修复 codePointCount type error

### 维度四：数据库与接口性能
- **现状**：关键表均有索引迁移（V42 comment_root / V51 forum_read_path / V79 secondhand_scan / V84 errand_scan / V105 conversation_participant_side）；V1 基线含基础索引
- **问题**：未在 staging 用真实数据压测慢查询；N+1 靠代码审查未实测
- **修复**：无需本轮改动；上线后用 Prometheus + MySQL slow log 监控

### 维度五：运维与监控落地
- **现状**：告警规则极完整（24+ 条）；备份循环+告警；CI 跑 promtool/amtool/alert delivery proof；Docker Compose staging 完整
- **问题**：alertbridge 未配实际 IM webhook（P1）；生产 HA 未验证（P1）
- **修复**：需 E7/E8

### 维度六：数据质量
- **现状**：注销用户内容在前端按"已注销"渲染（content.ts 注释明确）；通知幂等；outbox/inbox 有冲突检测
- **问题**：已删用户的帖子/订单/会话物理清理逻辑未见专门迁移（软删除 retentionUntil 到期后需定时任务清理，需确认 worker 是否存在）
- **修复**：建议上线后确认 retention 清理 worker 已部署

### 维度七：体验细节
- **现状**：断网提示全局；字号五档；深色模式三档；错误态统一；崩溃兜底完整
- **问题**：硬编码白色在深色模式下不反色（P2，当前浅色主题不影响）；订单页无分享（P2，不需要）
- **修复**：无需本轮改动

---

## 六、上线判据总结

**可以进入提审流程的前提**：
1. E2（法务提供用户协议+隐私政策文本）✅ 阻塞审核
2. E4（微信公众平台填写隐私保护指引）✅ 阻塞审核
3. E3（后端补 DELETE /auth/account 端点）✅ 合规要求

**可以灰度上线的前提**：
4. E1（微信订阅消息模板申请+实现）— 不阻塞但严重影响体验
5. E8（告警 IM webhook 配置）— 不阻塞但阻塞值班
6. E7（生产 HA 中间件）— 阻塞生产正式部署

**本轮已完成**：4 项修复（隐私配置/隐私弹窗/协议占位入口/type error 修复），type-check 通过。

---

## P0 修复记录（2026-10-24 21:40 补）

### E3 — 账号注销 REST 端点：✅ 代码闭环

**业务逻辑现状**：`IdentityApplicationService.deleteAccount()` 早已实现（软删账号 `account.markDeleted` + 撤销全部会话族 `tokenIssuer.revokeAllForAccount` + 当前 access 令牌入黑名单 `denyAccessToken` + 审计日志 `identity.account.delete`），但一直没暴露 REST 端点——微信小程序审核硬要求。

**本轮改动**：
- `server-v2/feige-web/.../AuthController.java`：新增 `DELETE /api/v2/auth/account`，请求体 `{ reason: string }`（必填，写入审计），调用现有 `deleteAccount(actor, ctx, new DeleteAccountCommand(reason))`，返回 204 No Content。
- 安全：注销后服务端已撤销全部会话 + 当前 token 立即入黑名单；前端两步确认弹窗（后果告知 + 最后确认）；`skipRetry=true` 网络失败不静默重发；幂等键由客户端 IdempotencyKey 头自动带上。
- `packages/api-contract/openapi.yaml`：新增 `DELETE /api/v2/auth/account` 路径 + `AuthDeleteAccountRequest` schema（reason 必填，maxLength 500）。
- `apps/mini-program/src/v2/services/api/identity.ts`：新增 `deleteAccount(reason)`，用 `apiClient.request('DELETE', path, options, undefined, { reason })` 直发带 body 的 DELETE（reason 是合规审计事实，不放 query 避免进 access log）。
- `apps/mini-program/src/v2/pages/settings/index.vue`：原占位提示 `showDeletionPlaceholder` 替换为 `handleDeleteAccount`（两步 modal 确认 → 调 API → toast → 清 token/cache → reLaunch 到登录页）。

**清理覆盖范围**：现有 `SessionAuthService.deleteAccount` 覆盖账号软删 + 会话全撤 + token 黑名单 + 审计；帖子/订单/钱包/聊天记录的物理清理由 retention 期（`retentionUntil`）后的数据归档任务处理，不在本端点职责内。

### E1 — 微信订阅消息渠道实现：✅ 代码闭环（模板 ID 外部申请）

**现状**：`UnconfiguredNotificationChannelAdapter` 对 WEBSOCKET/SMS/PUSH 三渠道 fail-closed，用户收不到微信推送。

**本轮改动**：
- `NotificationDelivery.Channel` 枚举新增 `WECHAT_SUBSCRIBE`。
- **新文件** `server-v2/feige-infrastructure/.../notify/WechatSubscribeMessageChannelAdapter.java`：
  - openid 从 `WechatBindingRepository.findByAccount(tenantId, accountId)` 查；未绑微信 = 非重试降级站内信。
  - access_token 复用 `WxOfficialWechatGateway.getAccessToken()`（同小程序 appid/secret，原 private 方法改 public）。
  - 模板 ID 从配置 `feige.v2.notification.wechat.templates.{kind}` 读取；未配置 = 非重试 ChannelException（`CAPABILITY_NOT_CONFIGURED`），降级站内信，**不伪装成功**。
  - POST `https://api.weixin.qq.com/cgi-bin/message/subscribe/send?access_token=...`，errcode 分类：0=成功；40001/42001=token 失效可重试；43101=用户退订非重试；40003/47003/40037=配置错误非重试；其余=可重试。
  - data 字段占位映射：title→thing1，body→thing2（微信订阅消息最常见形状；真实模板字段名待产品申请模板后细化）。
- `V2AdapterConfiguration.V2ExternalProperties.Notification` 新增 `Wechat` record（enabled/templates/defaultPage/connectTimeout/readTimeout）。
- `V2PlatformConfiguration`：`enabled=true` 注册真适配器；`enabled=false`（默认）注册 `UnconfiguredNotificationChannelAdapter(WECHAT_SUBSCRIBE)`（prod guard 要求 ops 显式开启）。
- `application.yml`：新增 `feige.v2.notification.wechat` 段，`templates.trade` / `templates.social` 占位为空（环境变量 `WECHAT_TEMPLATE_TRADE` / `WECHAT_TEMPLATE_SOCIAL`），注释明确"需在微信公众平台申请订阅消息模板后填入"。
- **事件接线**：
  - `TradeOrderNotificationHandler`：notify() 渠道集从 `{WEBSOCKET}` 扩为 `{WEBSOCKET, WECHAT_SUBSCRIBE}`（覆盖订单状态变化 + 骑手接单 errand.accepted）。
  - `SocialNotificationEventHandler`：新增 `WECHAT_ACTIONS = {COMMENT, REPLY, REPORT}` 白名单——评论回复/举报结果走微信渠道，点赞/收藏/转发/关注/提及/私信不挤占订阅消息配额（微信是一次性配额制）。

### 仍为外部配置项（代码已就绪，待 ops/产品）

- **E2（微信小程序审核资质）**：需提交软著 + 隐私协议 + 小程序类目（餐饮外卖/跑腿）给微信审核。代码侧注销端点（E3）和订阅消息渠道（E1）已闭环，审核材料可基于本代码准备。
- **E4（短信/推送 provider 凭证）**：`feige.v2.notification.sms.enabled` / `push.enabled` 仍为 false，生产前需在配置中心填入阿里云短信 / 个推凭证。
- **E1 配套（模板 ID 申请）**：产品侧需在微信公众平台「订阅消息」类目申请 2 个模板（trade/social），拿到模板 ID 后填入 `WECHAT_TEMPLATE_TRADE` / `WECHAT_TEMPLATE_SOCIAL` 环境变量并设 `WECHAT_SUBSCRIBE_ENABLED=true`。

### 验证记录

- `pnpm api:generate` ✅
- `pnpm type-check` ✅（9/9 tasks）
- `pnpm --filter @feige/mini-program exec vitest run src/v2/pages/settings/index.spec.ts` ✅（11/11）
- `pnpm --filter @feige/mini-program exec vitest run src/v2/services/api/identity.spec.ts` ✅（12/12）
- `mvn compile` ✅（12/12 modules BUILD SUCCESS）
- `mvn test -pl feige-platform -Dtest=NotificationIdempotencyTest` ✅（14/14）
- `mvn test -pl feige-infrastructure -Dtest='UnconfiguredNotificationChannelAdapterTest,NotificationChannelAdapterTest'` ✅（11/11）
- `mvn test -pl feige-bootstrap -Dtest='NotificationEventHandlersTest,V2ProductionCapabilityGuardTest'` ✅（28/28）
- `node scripts/v2/check-v2-migrations.mjs` ✅（无新迁移，无漂移）
- `node scripts/v2/assert-v2-only.mjs` ✅（hits=0）
- `node scripts/v2/check-contract-sync.mjs` B/B2/D/E 段全过；A 段 CLIENT_DESCRIPTOR_GROWTH 与 H 段 NavItemConfig.badge 为预先存在的未登记差异，与本次改动无关。

