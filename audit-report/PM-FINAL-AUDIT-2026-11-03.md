# 肥哥校园 V2 全量功能与质量终审报告（PM 终审版 v1.2）

**审查日期**：2026-11-03  
**现状对账**：2026-11-06  
**审查范围**：`server-v2`、`apps/mini-program`、`apps/admin`、`packages/*`、`docker-v2`、`k8s-v2`、`scripts/v2`  
**审查方式**：代码逐链路阅读 + 契约/迁移/权限机械对账 + 静态门禁 + 类型检查 + 后端编译  
**未执行**：真实微信支付沙箱、真实回调、双副本 WS、微信真机、支付/提现并发压测  
**最终结论（2026-11-06 对账）**：**仍不是“功能完善/可上线”状态，但“5 个 P0 全开”的旧表述已过期**。当前是 **3/5 P0 已修（P0-01/04/05）、2/5 P0 为并行 WIP（P0-02/03）**；**12/14 P1 已修/复核，2/14 P1 为 WIP（P1-01/02）**；E3 外部证据（微信沙箱、双副本 WS、真机、告警送达）仍缺失。因此发布结论仍是 **NO-GO**，但理由从“P0 全开”更新为“2 个 P0 未落链 + 外部证据未齐”。

> **执行状态以 [PM-EXEC-PROGRESS-2026-11-03.md](file:///C:/Users/Admin/Desktop/feige-campus/audit-report/PM-EXEC-PROGRESS-2026-11-03.md) 为准。** 本报告下方“缺陷登记册”保留原始发现与修复要求；已修项在状态表中标注 DONE，不再当作待修项。

> **版本说明**：本版已把 v1.0 的勘误与补充合并进主报告。关键更正：
> 1）`requiresApproval=true` 共 20 个，审批中心覆盖 7 个，未覆盖 13 个 = 12 个跑腿/履约动作 + 1 个 `BALANCE_ADJUST`，不是“13 个跑腿动作”；
> 2）P1-01 只在“审批已消费且退款命令已投出、随后资金侧失败”时卡死，业务动作整体回滚时审批可复用；
> 3）P1-02 的真正缺口是“退款命令进入队列后失败/回执丢失，订单没有失败回执消费者”，不是同步拒绝；
> 4）P0-04 当前微信出款适配器只返回 `ACCEPTED_ASYNC`，同步成功路径是未来/其他网关的条件风险；
> 5）P0-05 需要先拿到 B 校 `businessEventId`，不是可枚举漏洞，但一旦获得即可跨租户记账。

## 0.0 现状对账（2026-11-06，必须优先阅读）

| 卡 | 状态 | 当前读数/证据 |
|---|---|---|
| P0-01 定时帖编辑绕过重审 | **DONE** | `ContentScheduledEditReviewTest` 5/5、content 模块 187/187、真库 IT 2/2；证据 `audit-evidence/20261103-pmx-p0-01/` |
| P0-02 跑腿售后重复退款 | **DELEGATED WIP** | 并行 commerce WIP；只读复跑 `ErrandV4FulfillmentFlowTest + ErrandSettlementIdempotencyTest` **47/47**；未落链、无 P0-02 真库 IT，不能签收 |
| P0-03 退款在途重投收益 | **DELEGATED WIP** | 同上 47/47；未落链、无真库 IT，不能签收 |
| P0-04 真实出款双出 | **DONE** | money 134/134、真库 IT 2/2、契约 202/202；E3 微信沙箱未跑 |
| P0-05 跨校资金红冲 | **DONE** | money 134/134、真库 IT 9/9、契约 202/202；Finance/Security 签字未完成 |
| P1-01 强制退款审批号当工单号 | **DELEGATED WIP** | 当前 `V2AdminOrderController` 仍把 approvalId 传入 ticketId；WIP 未落链 |
| P1-02 二手退款队列失败无重投 | **DELEGATED WIP** | 当前 `SETTLEMENT_SUBMIT` 仍只扫 completed 单；WIP 未落链 |
| P1-03/04 审批覆盖与统一校验 | **DONE** | D2=9 个真资金审批 + 11 个假标记删除；platform 410/410、web 1079/1079、矩阵 2/2 |
| P1-05 资金出口 MFA | **DONE** | web 24/24、admin 42/42；真实 TOTP 浏览器 E2E 未跑 |
| P1-06/07/08 权限键漂移 | **DONE** | admin 41/41；真实登录态 E2E 未跑 |
| P1-09 私信发起方自接受 | **DONE** | social 9/9 |
| P1-10 注销后不能重注册 | **DONE** | HEAD 既有匿名化机制 + 真库 IT 1/1；释放有最长约 1 小时+批处理延迟 |
| P1-11 通知类目死路 | **DONE** | 新增 2 例；mini 全量 1955/1955（后续 2020/2020） |
| P1-12 举报结果通知无结论 | **VERIFIED-EXISTING** | HEAD 已有 outcome 回读+结果页；social 10/10 |
| P1-13 媒体删除链 | **DONE** | 删除级联/回收在 HEAD 闭环；V142 隐私政策章节；迁移 142/142 |
| P1-14 自助提现 capability/POST | **DONE（D1=关闭并隐藏）** | capability 恒 false、POST 503 同源；web 12/12、mini 40/40 |
| P2-01～10 | **按 D7 处理** | 隐藏入口/删假权重/明确不承诺；详见进度台账与 `0e73380d` |

**结论**：

- 旧报告的“5 个 P0 全开”**已过期**；截至 2026-11-06 是 **3 个 DONE、2 个 WIP**。
- 旧报告的“14 个 P1 全开”**已过期**；当前 **12 个 DONE/VERIFIED、2 个 WIP**。
- **仍不能发布**：P0-02/03 未落链且无真库 IT；P1-01/02 未落链；E3 外部证据未齐；资金/安全签字未完成。
- 本报告下方 P0/P1 详细章节保留“原始缺陷与修复要求”，状态以本节和进度台账为准。

---

# 0. 一页结论

| 维度 | 结论 |
|---|---|
| 产品定位 | V2-only 校园社区 + 二手担保交易 + 校园跑腿 + 平台资金/运营后台 |
| 功能广度 | 覆盖 455 个 API、49 个小程序页面、62 条后台路由、160 张表；广度强 |
| 核心账务 | 双分录、担保、结算、四方对账、补偿设计强，是系统最扎实的部分 |
| 逻辑正确性 | 原始发现 5 个 P0；截至 2026-11-06 **3 个 DONE、2 个 WIP**（P0-02/03 未落链） |
| 治理一致性 | P1-03/04/05 已 DONE：D2 收敛为 9 个真资金审批、11 个假标记删除；资金出口已接 MFA |
| 真实可用性 | P1-13/14 已按 D5/D1 处理；广告位/课表/骑手收益明细仍按 D7 隐藏/延后 |
| 发布结论 | **仍 NO-GO**：P0-02/03、P1-01/02 未落链；E3 沙箱/双副本 WS/真机/告警未跑 |
| PM 最该先拍板 | 自助提现是否首发；审批/MFA 覆盖范围；媒体删除承诺；账号注销后能否重注册；首发外部能力清单 |

## 0.1 五个 P0（含 2026-11-06 状态）

| ID | 缺陷 | 影响 | 现状 |
|---|---|---|---|
| P0-01 | 定时发布帖编辑后绕过重审，到点直接发布 | 内容合规绕过，可发布违规内容 | **DONE**（单测 5/5、模块 187/187、IT 2/2） |
| P0-02 | 跑腿售后期争议可重复裁决，派生两笔全额退款 | 同一单双退，资金损失 | **DELEGATED WIP**（只读 47/47，未落链/无 IT） |
| P0-03 | 跑腿退款在途时，结算扫描仍重投骑手收益 | 买家退款 + 骑手收益两头出钱 | **DELEGATED WIP**（只读 47/47，未落链/无 IT） |
| P0-04 | 真实出款“钱已出、余额又退回/可再提” | 渠道已打款，余额又解冻，可再次提现 | **DONE**（money 134/134、IT 2/2；E3 沙箱未跑） |
| P0-05 | 跨校资金红冲未校验原分录租户 | 租户隔离缺口，可跨校冲账 | **DONE**（money 134/134、IT 9/9；签字未完成） |

## 0.2 十四个 P1（含 2026-11-06 状态）

| ID | 缺陷 | 现状 |
|---|---|---|
| P1-01 | 强制退款把审批单号当退款工单号 | **DELEGATED WIP**（当前代码仍用 approvalId 当 ticketId） |
| P1-02 | 二手退款队列失败后无重投出口 | **DELEGATED WIP**（当前扫描仍只覆盖 completed 单） |
| P1-03 | 审批中心只覆盖 7 个动作 | **DONE**（D2：9 真审批 + 11 假标记删除） |
| P1-04 | 13 个 `requiresApproval` 动作只校验 approvalId 非空 | **DONE**（统一校验/执行；矩阵 2/2） |
| P1-05 | 强制退款/提现放款无 MFA | **DONE**（web 24/24、admin 42/42；TOTP E2E 未跑） |
| P1-06 | 页面发布权限键漂移 | **DONE**（admin 41/41） |
| P1-07 | 安全策略页跨两个权限键 | **DONE**（段级显隐） |
| P1-08 | 积分商城核销 tab 跨键 | **DONE**（tab 级显隐） |
| P1-09 | 陌生私信发起方可自己接受 | **DONE**（social 9/9） |
| P1-10 | 注销后手机号/微信永久不能再注册 | **DONE**（HEAD 机制 + IT 1/1；释放有批处理延迟） |
| P1-11 | 通知类目空页 + hasMore 死路 | **DONE**（mini 1955/1955） |
| P1-12 | 举报结果通知没有结论 | **VERIFIED-EXISTING**（social 10/10） |
| P1-13 | 媒体删除链未闭环 | **DONE**（HEAD 闭环 + V142 政策；迁移 142/142） |
| P1-14 | 自助提现 capability 与 POST 不一致 | **DONE（D1=关闭并隐藏）**（web 12/12、mini 40/40） |

---

# 1. 审查方法、证据等级与报告口径

## 1.1 已执行并通过的机械检查

| 检查 | 结果 |
|---|---|
| `scripts/v2` 静态门禁 10 个 | 全部 `EXIT=0` |
| 契约测试 | **202/202 通过** |
| 管理后台 `vue-tsc --noEmit` | `EXIT=0` |
| 小程序 `vue-tsc --noEmit` | `EXIT=0` |
| 后端 `mvn test-compile` | `EXIT=0` |
| 契约同步 | 455 操作 / 374 路径；后端 455 个 Mapping 已比对；前端在调的 447 条全部有处理器 |
| 迁移/表目录 | 140 迁移 / 140 回滚 / 160 表 / 孤儿表 0 |
| 指标契约 | 65 条指标、31 条告警引用、44 条规则、10 面板全部对账通过 |

**门禁自报的盲区**：

- 前端 **10 处调用解析不出路由**（动态路径）；
- 响应/出参有 **506 条“判不了”**、必发格到场有 **491 处判不了**；
- 这些不计入通过，因此 **门禁绿 ≠ 业务无 bug**。

## 1.2 证据等级

| 等级 | 含义 | 本报告用法 |
|---|---|---|
| A | 命令输出/类型检查/编译通过 | 只证明形状一致、可编译 |
| B | 关键代码逐行回读 + 状态机推演 | 用于确认 P0/P1 缺陷 |
| C | 代理报告/静态推测，未回读 | 只作为线索，不单独入账 |
| D | 需要 Docker/支付沙箱/真机/并发实测 | 列为未验证边界 |

**本报告只把 A/B 级结论写成“已确认”；C 级已剔除两条误报。**

## 1.3 报告口径

- “闭环”只表示代码路径存在且无硬编码拒绝，不表示当前环境已实测通过。
- “P0/P1/P2”按业务/资金/合规/体验影响分级，不等同于开发工作量。
- 所有金额、状态、路径以代码为准；契约描述与代码冲突时，以代码中的强制逻辑为准。
- 本报告可以作为 PM 风险登记册和验收基线，但不能作为“零 bug 证明”。

---

# 2. 产品定位与边界

## 2.1 是什么

- **校园社区**：帖子、提问、图片、失物招领、投票、组局、串文、转发、匿名、话题、板块、审核、举报、搜索。
- **二手担保交易**：发布、审核、还价、下单、支付、担保、发货、退款、仲裁、评价、会员、信用分、佣金/服务费。
- **校园跑腿**：报价、发布、支付、接单、取货、送达、收货码、自动完结、争议、SLA、救援、骑手资质/收益、结算。
- **平台资金**：钱包、支付、退款、账本、结算、四方对账、补偿、提现、支付通道配置。
- **增长运营**：积分、等级、签到、每日任务、积分商城、邀请码/阶梯/排行榜、会员。
- **校园服务**：公告、活动报名/付费/签到、课程/评分、协议、导航、客服、反馈、举报结果。
- **管理后台**：RBAC、内容/媒体/举报审核、二手/跑腿/订单/资金/提现、用户/认证/角色、页面装修/发布、通知/推送、审计/看板/导出。
- **低代码**：页面草稿、修订、发布、回滚、下线、运行时渲染，49 个注册组件/46 个已实现。
- **AI**：OpenAI 兼容 SSE 流式对话、RAG 引用、token 计量、失败回补。

## 2.2 不是什么

- 不是食堂/外卖/点餐系统；没有 SKU、购物车、菜品、普通商城订单。
- 没有优惠券/代金券/满减。
- 没有群聊；私信是严格 1:1，双方必须同校。
- 没有短信验证码登录；短信只用于通知。
- 没有身份证实名、人脸识别、未成年人年龄门禁。
- 没有多币种；二手/跑腿强制 CNY。
- 没有第三方 OAuth / API Key；只有 Bearer 会话。
- 没有原生 APNs/FCM；PUSH 是通用 HTTP 适配器。
- 没有分布式 tracing；没有运行时 OpenAPI 文档端点。
- 广告位只有后台 CRUD；C 端读取/曝光已按休眠面删除。
- 课程只有学生端目录+评分；课表/课件没有用户端出口。

## 2.3 角色模型

| 角色 | 说明 |
|---|---|
| `ANONYMOUS` | 未登录访客；仅公开校区/登录/注册/找回/回调/健康 |
| `STUDENT` | 已注册学生；认证状态由学生认证表达 |
| `MODERATOR` | 内容版主；仅论坛内容/举报/话题/板块 |
| `SCHOOL_ADMIN` | 校级管理员；功能面全量，但全局安全/支付/协议发布除外 |
| `PLATFORM_ADMIN` | 平台管理员；全部权限，跨校需显式 viewScope |
| `FINANCE_OPERATOR` | 财务运营；订单、资金流水、提现、导出、概况 |

---

# 3. 系统组成

## 3.1 后端 11 模块

| 模块 | 职责 |
|---|---|
| `feige-kernel` | 纯 Java 值对象、错误码、时间、游标、公共内核 |
| `feige-contracts` | API 记录、事件 envelope、错误协议 |
| `feige-identity` | 账号、登录、会话、MFA、学校/租户、认证、成长/邀请 |
| `feige-content` | 帖子、内容事实、访问策略、投票、组局、话题、搜索出口 |
| `feige-social` | 评论、私信、关注、表态、收藏、举报、拉黑、通知 |
| `feige-commerce` | 二手/跑腿状态机、履约策略、结算命令 |
| `feige-money` | 账本、钱包、支付、退款、结算、对账、补偿 |
| `feige-platform` | Outbox/Inbox/任务、媒体、审核、搜索、AI、通知、运营、课程、评分、推送、排课 |
| `feige-infrastructure` | jOOQ、Redis、RabbitMQ、ES、S3、ClamAV、微信/天阙、Outbox/Inbox/Job |
| `feige-web` | REST、SSE、WebSocket、安全过滤器、权限拦截器 |
| `feige-bootstrap` | Spring Boot 装配、Flyway、能力矩阵、事件消费者/Worker |

## 3.2 前端与共享包

| 组成 | 规模/能力 |
|---|---|
| 小程序 | Taro 4.3 + Vue 3.5；25 主包 + 24 分包 = **49 页**；自定义五槽 tabBar、darkmode、隐私检查、H5 |
| 管理后台 | Vue 3.5 + Element Plus 2.14 + ECharts 6 + wangEditor 5 + Sentry 9 + Playwright；**62 条路由** |
| `packages/api-contract` | OpenAPI 3.1、生成 TS 类型、6 个事件 schema、低代码 5 个注册表 |
| `packages/api-core` | LRU、重试、401 写请求不重试、Base64、分页/错误类型 |
| `packages/ui` | EmptyState、ErrorBoundary、LoadingButton、Skeleton、LanguageSwitcher |
| `packages/i18n` | zh-CN / zh-TW / en-US / ja-JP |

## 3.3 数据与 API

- **455 个操作 / 374 条路径**。
- 操作分布：`admin` 194、`secondhand` 51、`errand` 37、`auth` 20、`dm` 17、`contents` 15、`users` 15；其余为收藏/通知/地址/活动/认证/媒体/邀请/评论/钱包/支付/搜索/AI/话题/关注/隐私/回调/健康/任务/举报/Feed 等。
- **140 个 Flyway 迁移 + 140 个回滚**；**160 张表**。
- 数据库是全新库 `feige_campus_v2`，`baseline-on-migrate=false`；不是 V1 原位升级。

## 3.4 部署与运行

- Compose 18 个服务：MySQL 8.4、MySQL 副本、Redis 7.4、RabbitMQ 4.3、ES 8.17、MinIO、ClamAV、backend、nginx、backup、Pushgateway、Prometheus、Alertmanager、Alertbridge、Grafana、cAdvisor、node-exporter、mq-definitions。
- K8s：base + staging/prod overlay，含 Deployment、HPA、PDB、NetworkPolicy、Ingress、ServiceMonitor。
- 观测：Actuator health/readiness、Prometheus、Grafana、Alertmanager、结构化日志（traceId/tenantId/actorId/eventId）；**无分布式 tracing**。
- 安全：JWT、租户过滤器、限流、`X-Client-Version` 门、停写闸门、管理端 IP 白名单、回调 IP 白名单、管理员 MFA、CORS 关闭、严格 JSON。

## 3.5 质量与门禁

- 后端 627 个测试文件；小程序 141 个 spec；管理后台 86 个 spec。
- ArchUnit、Testcontainers、JaCoCo（集成 0.55 / 单测 0.75）、SpotBugs、OWASP Dependency-Check、ZAP、pnpm audit。
- `scripts/v2` 20+ 门禁；CI 6 个工作流。

---

# 4. 功能全清单（按域）

> 状态定义：**闭环** = 代码路径存在且无硬编码拒绝；**条件** = 需外部配置；**部分** = 页面/接口存在但业务未完全接通；**未闭环** = 硬阻断或明确未实现。

## 4.1 身份、账号与学校

| 功能 | 用户端 | 管理端 | 状态 |
|---|---|---|---|
| 手机号+密码注册/登录+图形验证码 | 是 | — | 闭环 |
| 微信静默登录+手机号授权 | 是 | — | 条件（appid/secret） |
| 登录失败锁定（5 次/15 分钟，可配） | 是 | — | 闭环 |
| 会话刷新/退出/设备列表/单会话下线 | 是 | — | 闭环 |
| 改密/密保/忘记密码/MFA | 是 | 安全策略 | 闭环 |
| 账号注销（软删，保留 3 年） | 是 | — | 闭环，但注销后不能重注册（P1-10） |
| 学校切换/多校租户/跨校策略 | 是 | 访问策略 | 闭环 |
| 学生认证（学生证/校园卡/在读证明/学信网/线下/EDU 邮箱） | 是 | 认证审核 | 条件（材料存储） |
| 封禁申诉 | 是 | — | 闭环 |
| 用户管理/角色/权限/登录日志 | — | 是 | 闭环，但有权限键漂移（P1-06/07/08） |

**缺口**：无短信 OTP 登录、无实名/人脸、无未成年人门禁、无账号数据导出；注销后手机号/微信永久占位。

## 4.2 内容社区

| 功能 | 状态 |
|---|---|
| 普通帖/提问/图片/失物招领/转发/投票/组局/公告/草稿 | 闭环 |
| 草稿→审核→发布/驳回→隐藏/归档/删除 | 闭环 |
| 定时发布（最长 30 天） | **闭环但有 P0-01：编辑绕过重审** |
| Feed：推荐/关注/时间线/热门（14 天热度分） | 闭环；推荐 ON/OFF 实际同为时间线 |
| 话题广场/话题流/板块 | 闭环 |
| 评论/楼中楼/表态/收藏/举报/转发/串文 | 闭环 |
| 投票 2–4 项、组局报名/退出 | 闭环 |
| 匿名发帖/评论（帖子级作用域） | 闭环；需 `ANON_PERSONA_SECRET` |
| 机审+人审+敏感词+批量处置 | 闭环 |
| 作者中心/我的帖子/驳回原因/重提 | 闭环 |
| 内容搜索/聚合搜索/热搜 | 闭环；ES 可选，MySQL 镜像降级 |
| 举报结果页/裁决理由 | 部分（通知不闭环，P1-12） |

## 4.3 社交、私信与通知

| 功能 | 状态 |
|---|---|
| 关注/粉丝/关注卖家/拉黑/限制 | 闭环 |
| 收藏夹/收藏项 | 闭环 |
| 表态/点赞/目标用户列表 | 闭环 |
| 1:1 私信：会话/消息/图片/搜索/转发/撤回/引用/已读/免打扰/置顶 | 闭环 |
| 陌生请求：接受/隐藏/最多 3 条 | **有 P1-09：发起方可自己接受** |
| WebSocket 实时 + REST 轮询兜底 | 条件（Redis/WS） |
| 用户通知/平台通知/已读/偏好/免打扰 | 闭环；类目空页有翻页死路（P1-11） |
| 微信订阅消息/服务号 | 条件（模板 ID） |
| 资料隐私设置 | 闭环 |

## 4.4 二手闲置

| 功能 | 状态 |
|---|---|
| 发布/编辑/删除/下架/重新上架 | 闭环 |
| 图片≤9、类目、成色、价格、划线原价、交易方式、地点、匿名 | 闭环 |
| 发布资格：认证+免费额度+会员+毕业季 | 闭环 |
| 商品审核/类目成色/卖家关注/浏览足迹/求购 | 闭环 |
| 还价：发起/接受/拒绝/取消 | 闭环 |
| 订单：库存预占/支付/发货/退货/确认/取消/完成 | 闭环 |
| 退款：申请/同意/拒绝/撤销/超时自动审核 | **有 P1-02：队列失败后无重投出口** |
| 仲裁：发起/证据/裁决/执行 | 闭环 |
| 评价/评价申诉 | 闭环 |
| 担保轴/买家服务费/卖家佣金/会员折扣/费用快照 | 闭环 |
| 会员四档/信用分/信用事件 | 闭环 |
| 管理端：审核/佣金对账/仲裁/类目/用户档案/交易设置 | 闭环；强制退款有 P1-01 |

## 4.5 校园跑腿

| 功能 | 状态 |
|---|---|
| 报价/校区/区域/发布/接单广场/搜索/支付 | 闭环 |
| 状态机：待支付→已支付→已接单→已取货→已送达→完成/取消/争议 | 闭环 |
| 接单/放弃回池/取货/送达/位置上报/收货码 | 闭环 |
| 手机号展示窗口/联系事件/证据照片 | 闭环 |
| 自动完结/收货码完成/管理员完成 | 闭环 |
| 争议/售后期争议/催单/SLA/救援/风险申诉 | **有 P0-02/P0-03** |
| 交接/交接收件箱 | 闭环 |
| 骑手入驻/证件/培训/等级/时段/区域/在线/配额 | 闭环 |
| 骑手收益/结算/提现记录/评分 | 闭环；收益明细空（P2-03） |
| 管理端：工作台/SLA/风险/区域/骑手/配置 | 闭环；审批覆盖缺口（P1-03/04） |

## 4.6 资金、支付与结算

| 功能 | 状态 |
|---|---|
| 钱包余额/冻结/充值/账单 | 闭环 |
| 微信支付 APIv3 / 天阙 | 条件 |
| 支付意图/查询/退款/回调验签/IP 白名单 | 条件 |
| 双分录账本/不可变分录/幂等/CAS/行锁 | 闭环 |
| 结算/放款/佣金/服务费/补偿 | 闭环 |
| 四方对账/账单/差异/补偿/退款重试/释放预占 | 闭环 |
| 后台提现队列/放款/驳回 | 闭环；无 MFA/审批（P1-05） |
| 自助提现申请 | **未闭环：POST 无条件 503（P1-14）** |
| 微信商家转账出款 | 条件；有 P0-04 双出风险 |
| 支付通道配置/密钥保险柜/启停 | 闭环 |

## 4.7 成长、邀请与会员

| 功能 | 状态 |
|---|---|
| 积分来源/流水/等级/下一级进度 | 闭环 |
| 签到连续 3–10 分 | 闭环 |
| 每日任务：发帖/评论/点赞/签到/邀请/交易 | 闭环 |
| 积分商城：目录/兑换/核销码/核销/撤销退分 | 闭环 |
| 邀请码/兑换/邀请成绩/阶梯 3/5/10/20 人/排行榜 | 闭环 |
| 二手会员四档/购买/权益/到期预览 | 闭环 |
| 二手信用分/信用事件 | 闭环 |

## 4.8 校园服务

| 功能 | 状态 |
|---|---|
| 公告/活动列表/详情/报名/候补/取消/付费/签到 | 闭环 |
| 课程列表/详情/评分/评分聚合 | 闭环 |
| 课表/课件学生端读取 | **未闭环：只有后台导入/服务层（P2-02）** |
| 板块/话题/失物招领/组局/投票 | 闭环 |
| 协议/隐私政策/骑手协议/会员协议 | 闭环 |
| 底部导航/客服二维码/公告/帮助 FAQ | 闭环 |
| 反馈工单/管理员回复/我的反馈 | 闭环 |
| 小程序码/分享/海报 | 条件（微信凭据） |

## 4.9 媒体、搜索、AI、低代码

| 功能 | 状态 |
|---|---|
| 媒体上传/类型嗅探/配额/病毒扫描/机审/签名 URL | 条件（S3/ClamAV） |
| 媒体逻辑删除/物理回收 | **部分：retire 无调用方，删除帖子不删字节（P1-13）** |
| 内容搜索/聚合搜索/热搜/策略过滤 | 闭环 |
| AI 流式对话/RAG 引用/token 计量/失败回补 | 条件（AI 网关） |
| 低代码草稿/修订/发布/回滚/下线/运行时 | 闭环 |
| 低代码审批流/灰度发布 | **明确未实现（P2-05）** |
| 组件注册 49 / 运行时实现 46 | 部分（未实现组件降级） |

## 4.10 管理后台

| 分组 | 页面/能力 | 状态 |
|---|---|---|
| 运营 | 概况/看板/运营报表（增长/内容/留存/CSV） | 闭环 |
| 论坛 | 内容审核/媒体审核/举报裁决/话题/板块/论坛设置/敏感词/广告位 | 闭环；广告位 C 端未闭环（P2-01） |
| 跑腿 | 工作台/SLA/风险申诉/区域/骑手/收益/配置 | 闭环；收益明细空（P2-03） |
| 二手 | 商品审核/佣金对账/仲裁/类目成色/用户档案/交易设置 | 闭环 |
| 交易资金 | 订单/审批/资金流水/补偿/评价申诉/提现 | 闭环；审批/MFA 覆盖缺口（P1-03/04/05） |
| 用户认证 | 用户/角色/认证/访问策略/校区 | 闭环；权限键漂移（P1-06/07/08） |
| 小程序运营 | 编辑器/页面发布/导航/公告/活动/课程 | 闭环；页面发布权限键漂移（P1-06） |
| 客服 | 反馈/客服联系方式 | 闭环 |
| 增长 | 积分商城 | 闭环；核销 tab 跨键（P1-08） |
| AI | RAG 助手 | 条件 |
| 监控 | 看板/报表/审计/客户端错误/登录日志/安全策略/账号安全 | 闭环 |
| 设置 | 支付通道/校区/Feed/功能开关/协议/通知渠道/推送/收件箱 | 闭环 |

## 4.11 平台运行与安全

- Outbox/Inbox/死信重放/durable job、定时发布、交易超时、结算、证据保留、定位匿名化、IM 销毁、媒体回收、登录审计清理、Outbox 清理、配额守卫、AI 回补、活动过期、审批提醒。
- 限流、停写闸门、客户端版本门、管理端 IP 白名单、回调 IP 白名单、MFA、审计、导出、指标/告警/健康检查。
- 缺口：无分布式 tracing、无集中日志、无运行时 OpenAPI、媒体删除链未闭环、生产能力矩阵要求全部外部渠道真配置。

---

# 5. 功能完善度矩阵

定义：

- **L0 缺失**：没有实现。
- **L1 有壳**：页面/接口存在，但业务不通或只读骨架。
- **L2 单路径闭环**：主流程能走通，但异常/权限/幂等/测试不完整。
- **L3 完整闭环**：主流程 + 异常 + 权限 + 幂等 + 测试覆盖。
- **L4 生产成熟**：L3 + 真实外部集成 + 压测/恢复/合规证据 + 运营验证。

| 域 | 等级 | 判定 |
|---|---|---|
| 身份/账号 | **L3** | 主链完整；注销重注册、实名/未成年、数据导出缺失 |
| 内容社区 | **L2.5** | 主链完整；定时帖编辑 P0、推荐个性化未真、举报通知不闭环 |
| 社交/私信 | **L2.5** | 1:1 完整；请求接受 P1、通知翻页 P1、无群聊 |
| 二手 | **L3 核心 / L2 周边** | 担保/仲裁/退款强；强制退款/重试缺口；物流/券/分期缺失 |
| 跑腿 | **L2.5** | 履约强；售后双退/收益重投 P0；派单优化/保险缺失 |
| 资金 | **L3 账务 / L1 提现** | 账本/对账强；自助提现未开、出款双出风险、钱包无消费出口 |
| 管理治理 | **L2.5** | RBAC/审计框架强；审批/MFA/权限键执行不一致 |
| 运营工具 | **L2.5** | 看板/报表/推送/导出可用；广告位/课表/骑手明细未闭环 |
| 体验/i18n | **L2.5** | 四语种/暗色/字号；无障碍/真机/离线未验证 |
| 工程/运维 | **L3 静态 / L1 运行时** | 门禁/类型/编译强；Docker IT/支付沙箱/WS 多副本/压测未跑 |

**总评：L2.5，不是 L4。** 功能面广，但“完善状态”不成立。

---

# 6. 关键用户旅程与逻辑联动

## 6.1 用户旅程状态

| 旅程 | 步骤 | 状态 |
|---|---|---|
| 新用户 | 微信登录→选校→认证→Feed→发帖 | 主链闭环；注销后不能重注册 |
| 卖家 | 认证→发布→审核→还价/下单→发货→结算 | 主链闭环；强制退款/退款重试缺口 |
| 买家 | 浏览→还价→下单→支付→收货→退款/仲裁→评价 | 主链闭环；退款失败可能卡死 |
| 骑手 | 入驻→审核→接单→取货→送达→收益→提现 | 主链闭环；收益明细空、提现 503 |
| 发布者 | 发跑腿→支付→等接单→确认→争议 | 主链闭环；售后可双退 |
| 管理员 | 登录→RBAC→审核/处置→审批→审计/导出 | 主链闭环；审批/MFA 覆盖缺口 |
| 运营 | 装修/发布/活动/推送/看板 | 主链闭环；广告位 C 端未闭环 |

## 6.2 跨层联动审查

- **页面→API→后端**：契约门禁显示 455 个操作全部有处理器；前端 447 条调用全部有处理器；8 条非普通前端调用（回调/WS/SSE/健康/二维码）已登记。
- **API→DB**：160 张表全部登记，孤儿表 0；140 迁移/回滚一对一。
- **事件→消费者**：内容审核、评论回复、举报裁决、关注/点赞、交易支付、结算、搜索镜像、统计、审批提醒、管理端推送均有消费者或 Worker；但仍有“有生产无消费/有方法无调用”的休眠面（广告位 C 端、媒体 retire、课程课表）。
- **权限→菜单**：菜单 57 叶 vs 服务端 72 条路径规则，整体对得上；但存在页面发布、安全策略、积分核销三处跨键漂移。
- **状态机→前端动作**：二手/跑腿主状态机闭合；P0 均发生在“售后/退款/结算”复合状态，不在主流程。

## 6.3 明确未闭环的“休眠面”

| 面 | 代码事实 | PM 影响 |
|---|---|---|
| 广告位 C 端 | 管理端可建/启停；读者侧“当前在投”读取与曝光累加已删除 | 后台配置没有 C 端消费；广告收入闭环缺失 |
| 媒体删除 | `retire()` 无生产调用方；`release()` 是配额空操作 | 删除帖子/注销账号不删图片字节；7 天回收策略无对象进入（若桶侧生命周期另行配置，需部署证据） |
| 课程课表/课件 | 后台可导入学期/排课/课件；学生端只有课程目录+评分 | 学生端没有“我的课表/课件下载” |
| 骑手收益明细 | 后台页面“明细”为空 `el-empty`；接口只返回累计/余额/最近提现 | 运营不能按单查收益 |
| Feed 个性化 | 推荐 ON/OFF 实际同为时间线；权重只读、后端未登记 | 推荐不是真个性化，不能运营调权 |
| 低代码审批/灰度 | 代码明确 v1 不做；发布即 100%，只能回滚/下线 | 无“提交人≠审批人”、无灰度 |
| 安全策略阈值 | 新设备/新 IP 连续 N 次阈值后端未开通，前端隐藏 | 只能开关告警，不能配阈值 |

---

# 7. 缺陷登记册

## 7.1 P0（Stop-the-line，修前不应上线）

### P0-01 定时发布帖编辑后绕过重审，到点直接发布

**现状（2026-11-06）：DONE。** `Content.editContent` 已对“过审持有”的 UNDER_REVIEW 帖清空 review/publishAt/机审结论并重置 SLA；`ContentScheduledEditReviewTest` 5/5、content 模块 187/187、真库 IT 2/2。证据见 `audit-evidence/20261103-pmx-p0-01/`。下列为原始缺陷与修复要求，保留用于审计追溯。

**证据**：
- 过审未到点：`Content.approve` 保持 `UNDER_REVIEW` 并记 `publishAt`。见 [Content.java:204](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-content/src/main/java/com/feige/v2/content/domain/Content.java#L204)。
- 编辑：`editContent` 只在 `status == PUBLISHED` 时清空 `review`；`UNDER_REVIEW` 保留旧审核。见 [Content.java:378](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-content/src/main/java/com/feige/v2/content/domain/Content.java#L378)。
- 机审 RISKY/ERROR 只写 `machineDecision`，不清旧 review。见 [ContentApplicationService.java:384](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-content/src/main/java/com/feige/v2/content/application/ContentApplicationService.java#L384)。
- `publishIfDue` 只看 `review.approved()`。见 [Content.java:231](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-content/src/main/java/com/feige/v2/content/domain/Content.java#L231)。

**影响**：定时帖可在过审后改正文/图片为违规内容，仍自动发布；内容合规 P0。  
**修复方向**：编辑 `UNDER_REVIEW` 且有 `publishAt`/旧 review 时，强制清空旧审核、回到待审、重算 SLA；机审 RISKY/ERROR 必须使 `publishIfDue` 失效。  
**测试缺口**：`ContentScheduledPublishTest` 只有 hold/due/非法排期四个用例，无“编辑后不发布”。

### P0-02 跑腿售后期争议可重复裁决，派生两笔全额退款

**现状（2026-11-06）：DELEGATED WIP，未签收。** 并行 commerce 泳道已在工作树加入“在途退款工单”守卫；本会话只读复跑 `ErrandV4FulfillmentFlowTest + ErrandSettlementIdempotencyTest` **47/47**，但代码未落链、无 P0-02 真库 IT，不能写成 DONE。下列为原始缺陷与修复要求。

**证据**：
- 第一次裁决支持用户：`settlementState == SETTLEMENT_FAILED` 允许进入退款分支，生成 T1。见 [ErrandOrder.java:824](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrder.java#L824)。
- 第一次退款未回执时，用户可再次开售后争议；`openPostCompletionDispute` 只检查“没有 OPEN 争议”，不检查 `pendingRefundTicket`。见 [ErrandOrder.java:756](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrder.java#L756)。
- `PaymentState.refundable()` 对 `REFUND_REQUESTED` 仍返回 true。见 [PaymentState.java:31](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/support/PaymentState.java#L31)。
- 应用服务每次现造新工单 T2。见 [ErrandDisputeService.java:161](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandDisputeService.java#L161)。
- 聚合用 T2 覆盖 `pendingRefundTicket`，再投退款；T1 回执因工单号不匹配被拒。

**影响**：同一跑腿单可退两次；T1 回执被拒后订单卡在 `REFUND_REQUESTED`。  
**条件**：`settlementState` 为 `SETTLEMENT_FAILED`/`NOT_SETTLED`；若已 `SETTLED` 聚合会拒绝。  
**修复方向**：`resolvePostCompletionDispute` 在 `pendingRefundTicket != null` 时拒绝；必须先等回执/关闭在途退款。  
**测试缺口**：无并发/重复裁决测试。

### P0-03 跑腿退款在途时，结算扫描仍会重投骑手收益

**现状（2026-11-06）：DELEGATED WIP，未签收。** 工作树已在 `SETTLEMENT_SUBMIT` completed 分支加入 `REFUND_REQUESTED` 跳过、`earningCommand` 加入退款在途 invariant；只读 47/47 绿，但未落链、无真库 IT。下列为原始缺陷与修复要求。

**证据**：
- `SETTLEMENT_SUBMIT` 的 completed 分支只判 `settlementState == SETTLED`，不判 `paymentState == REFUND_REQUESTED`。见 [ErrandCompletionService.java:419](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/ErrandCompletionService.java#L419)。
- `replaySettlement` → `earningCommand` 无退款在途守卫。见 [ErrandOrder.java:472](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/domain/errand/ErrandOrder.java#L472)。
- 二手侧同分支明确有 `!order.refundInFlight()`，跑腿侧漏了。

**影响**：买家退款在途、骑手收益又重投成功，担保池两头出钱。  
**条件**：订单已完成，`settlementState` 为 `SETTLEMENT_FAILED`/`SETTLEMENT_REQUESTED`。  
**修复方向**：completed 分支在 `paymentState == REFUND_REQUESTED` 时跳过；补“退款在途 + 结算扫描”集成测试。

### P0-04 真实出款存在“钱已出、余额又退回/可再提”的双出路径

**现状（2026-11-06）：DONE（E2），E3 未跑。** 已新增 V141 `channel_ref/channel_accepted_at`、`PAYOUT_ACCEPTED/STUCK` 状态；受理后禁止驳回/自动解冻；同步成功账本失败转 STUCK + 补偿工单；新增确认到账/失败端点与 UI。money 134/134、真库 IT 2/2、契约 202/202；微信沙箱未跑。下列为原始缺陷与修复要求。

**证据**：
- `completeWithdrawal` 先渠道出款，再落账本。见 [WalletApplicationService.java:282](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-money/src/main/java/com/feige/v2/money/application/WalletApplicationService.java#L282)。
- 渠道 `ACCEPTED_ASYNC` 时结算单保持 `PENDING`，排对账任务。
- 但 `rejectWithdrawal` 只要求 `PENDING`；`ACCEPTED_ASYNC` 仍是 PENDING，可被驳回并解冻。见 [WalletApplicationService.java:425](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-money/src/main/java/com/feige/v2/money/application/WalletApplicationService.java#L425)。
- 若渠道同步成功但账本落账失败，`releaseFailedPayout` 解冻余额但不冲正渠道。见 [WalletApplicationService.java:408](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-money/src/main/java/com/feige/v2/money/application/WalletApplicationService.java#L408)。

**影响**：渠道已受理/已打款，用户余额又退回，可再次提现。  
**条件**：真实出款渠道开启；当前微信出款适配器只返回 `ACCEPTED_ASYNC`；若未来网关返回同步成功，第二条路径也存在。  
**修复方向**：引入 `PAYOUT_ACCEPTED` 独立状态；受理后禁止驳回/解冻，只能对账收敛；同步成功但账本失败不得直接解冻。

### P0-05 跨校资金红冲：工单只校验本校，原分录没有校验归属

**现状（2026-11-06）：DONE（E2）。** 已校验 `posting.tenantId == case.tenantId`、每腿 `sourceId == case.subjectId`；红冲即结单；新增候选原始事件查询端点 + 管理端下拉选择。money 134/134、真库 IT 9/9、契约 202/202；Finance/Security 签字未完成。下列为原始缺陷与修复要求。

**证据**：
- 控制器只校验工单属于本校：`requireCaseInTenant`。
- `reverseAsCompensation` 只检查工单 OPEN，然后直接 `ledger.reverse(originalBusinessEventId, ...)`；不校验原分录属于该工单/本校，也不在红冲后关闭工单。见 [ReconciliationApplicationService.java:262](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-money/src/main/java/com/feige/v2/money/application/ReconciliationApplicationService.java#L262)。
- `ledger.reverse` 使用原分录自己的 tenantId 记账。见 [LedgerApplicationService.java:140](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-money/src/main/java/com/feige/v2/money/application/LedgerApplicationService.java#L140)。

**影响**：A 校财务如拿到 B 校 `businessEventId`，可在 A 校工单下反向冲 B 校账；同一 OPEN 工单可反复用于不同事件。租户隔离 P0。  
**条件**：需要先获得 B 校 `businessEventId`；不是可枚举漏洞，但一旦获得即可跨租户记账。  
**修复方向**：校验 `posting.tenantId == case.tenantId`、原事件属于该工单差异；红冲成功后同事务推进/关闭工单。

## 7.2 P1（上线前应修或明确风险接受）

> 当前状态见 §0.2：12 个 DONE/VERIFIED，2 个 DELEGATED WIP（P1-01/02）。下表保留原始缺陷与修复要求，不再代表全部未修。

| ID | 缺陷 | 证据 | 影响 |
|---|---|---|---|
| P1-01 | 强制退款把审批单号当退款工单号 | `V2AdminOrderController` 把 `requireApproval(body)` 传进 `ApproveRefund.ticketId`；见 [V2AdminOrderController.java:191](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminOrderController.java#L191)、[TradeApplicationService.java:94](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-commerce/src/main/java/com/feige/v2/commerce/application/TradeApplicationService.java#L94) | 审批已消费且退款命令已投出后，若资金侧失败，重试必须新审批 → 新 ticket → 被在途工单一致性拒绝；业务动作整体回滚时审批可复用 |
| P1-02 | 二手退款队列失败后无重投出口 | `SETTLEMENT_SUBMIT` 只扫已完成单；`REFUND_AUTO_APPROVAL` 要求 `pendingRefundTicket == null`；退款队列失败/回执丢失后不清空 | 退款命令进入队列后失败，订单永久停待退款，自动扫描不会再试 |
| P1-03 | 审批中心只覆盖 7 个订单动作 | `ApprovalAction` 只有 7 个；见 [V2AdminApprovalController.java:134](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminApprovalController.java#L134) | 未覆盖 13 个 `requiresApproval` 动作，无法在审批中心建真单 |
| P1-04 | 13 个 `requiresApproval` 动作只校验 approvalId 非空 | `requireApprovalRef` 只判 null；`AdminAuditService` 只判非空；见 [V2AdminErrandOrderController.java:392](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminErrandOrderController.java#L392)、[AdminAuditService.java:354](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-platform/src/main/java/com/feige/v2/platform/operation/AdminAuditService.java#L354) | 12 个跑腿/履约动作 + `BALANCE_ADJUST` 可被随机 UUID 冒充审批；审计只留自由文本 |
| P1-05 | 强制退款/提现放款没有 MFA | `HighRiskAction.FORCED_REFUND` 无调用点；提现放款不在枚举；提现控制器无 MFA；见 [HighRiskAction.java:22](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-identity/src/main/java/com/feige/v2/identity/domain/HighRiskAction.java#L22)、[V2AdminWithdrawalController.java:94](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminWithdrawalController.java#L94) | 资金出口只靠 RBAC/审批，无二次因子 |
| P1-06 | 页面发布权限键漂移 | 菜单 `miniapp.pages`；`POST /admin/pages` 落 `/pages/**` → `miniapp.editor`；见 [menu.ts:130](file:///C:/Users/Admin/Desktop/feige-campus/apps/admin/src/layout/menu.ts#L130)、[AdminPermissionInterceptor.java:132](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminPermissionInterceptor.java#L132) | 自定义角色菜单可见但发布 403 |
| P1-07 | 安全策略页跨两个权限键 | 菜单只 `security.policy`；页面调 IP 白名单需 `security.ip-whitelist`；见 [security/policy/index.vue:187](file:///C:/Users/Admin/Desktop/feige-campus/apps/admin/src/v2/views/security/policy/index.vue#L187)、[AdminPermissionInterceptor.java:165](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminPermissionInterceptor.java#L165) | 只授 policy 的角色页面内 403 |
| P1-08 | 积分商城核销 tab 跨键 | 菜单 `growth.rewards`；核销接口需 `growth.redemptions`；见 [menu.ts:156](file:///C:/Users/Admin/Desktop/feige-campus/apps/admin/src/layout/menu.ts#L156)、[AdminPermissionInterceptor.java:120](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminPermissionInterceptor.java#L120) | 自定义角色 tab 可见但 403 |
| P1-09 | 陌生私信发起方可自己接受 | `Conversation.acceptRequest` 只校验参与者，无 `requireReceiver`；见 [Conversation.java:129](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-social/src/main/java/com/feige/v2/social/domain/Conversation.java#L129)、[DirectMessageApplicationService.java:318](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-social/src/main/java/com/feige/v2/social/application/DirectMessageApplicationService.java#L318) | 绕过请求态 3 条上限 |
| P1-10 | 注销后手机号/微信永久不能再注册 | `identifierTaken` 只查凭据行，不看账号状态；注销不删凭据；见 [JooqCredentialRepository.java:147](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/identity/JooqCredentialRepository.java#L147)、[IdentityApplicationService.java:196](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/IdentityApplicationService.java#L196) | 合规注销等于永久封号；提示文案不符 |
| P1-11 | 通知类目空页 + hasMore 死路 | 服务端会返回空页+hasMore；前端置 empty，loadMore 要求 success；见 [NotificationApplicationService.java:239](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-social/src/main/java/com/feige/v2/social/application/NotificationApplicationService.java#L239)、[NotificationsPanel.vue:324](file:///C:/Users/Admin/Desktop/feige-campus/apps/mini-program/src/v2/pages/shared/NotificationsPanel.vue#L324)、[NotificationsPanel.vue:338](file:///C:/Users/Admin/Desktop/feige-campus/apps/mini-program/src/v2/pages/shared/NotificationsPanel.vue#L338) | 低频类目首屏空，无法继续翻页 |
| P1-12 | 举报结果通知没有结论 | 只发 SYSTEM 通知，contentId=null，bodyBearing=false；无成立/驳回/理由；见 [ReportApplicationService.java:224](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-social/src/main/java/com/feige/v2/social/application/ReportApplicationService.java#L224)、[Notification.java:139](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-social/src/main/java/com/feige/v2/social/domain/Notification.java#L139) | 举报人不知道结果，增加客服成本 |
| P1-13 | 媒体删除链未闭环 | `retire()` 无生产调用方；`release()` 配额空操作；见 [MediaApplicationService.java:786](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-platform/src/main/java/com/feige/v2/platform/media/MediaApplicationService.java#L786)、[JooqMediaAccessAdapter.java:121](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/storage/JooqMediaAccessAdapter.java#L121)、[MediaReclaimWorker.java:15](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-bootstrap/src/main/java/com/feige/v2/bootstrap/event/MediaReclaimWorker.java#L15) | 删除帖子/注销不删图片字节；7 天回收无对象；若桶侧生命周期另行配置，需部署证据 |
| P1-14 | 自助提现 capability 与 POST 不一致 | capability 按 payout 配置返回 enabled；POST 无条件 503；见 [V2WithdrawalController.java:98](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-web/src/main/java/com/feige/v2/web/rest/money/V2WithdrawalController.java#L98)、[V2WithdrawalController.java:128](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-web/src/main/java/com/feige/v2/web/rest/money/V2WithdrawalController.java#L128) | 前端显示可提现，提交必失败；钱包退款无出口 |

## 7.3 P2（完善度/运营缺口）

| ID | 缺口 | 影响 |
|---|---|---|
| P2-01 | 广告位只有后台 CRUD，C 端读取/曝光已删除 | 广告收入闭环缺失 |
| P2-02 | 课程课表/课件无学生端出口 | 学生端只有课程目录+评分 |
| P2-03 | 骑手收益明细空 | 运营不能按单查收益 |
| P2-04 | Feed ON/OFF 实际同为时间线，权重只读 | 推荐不是真个性化 |
| P2-05 | 低代码无审批/灰度 | 发布即 100%，只能回滚 |
| P2-06 | 安全策略新设备/新 IP 阈值未实现 | 只能开关告警 |
| P2-07 | AppID 仍是 `touristappid` | 不能正式发布 |
| P2-08 | 无分布式 tracing/集中日志 | 排障只有指标+日志 |
| P2-09 | 无运行时 OpenAPI | 联调依赖契约文件 |
| P2-10 | 通知未读数不按类目 | 切换类目数字不变 |

## 7.4 已排除的两条误报

1. **“搜索结果丢相关性顺序”**：`JooqContentRepository.findByIds` 明确按入参 `ids` 顺序返回，库内命中顺序不参与展示。见 [JooqContentRepository.java:490](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/content/JooqContentRepository.java#L490)。
2. **“拉黑只过滤列表、不过滤详情”**：`BlockVisibilityPort` 注释明确这是产品口径——直链详情仍按正常访问策略判定，拉黑是列表偏好，不是内容安全边界。见 [BlockVisibilityPort.java:9](file:///C:/Users/Admin/Desktop/feige-campus/server-v2/feige-content/src/main/java/com/feige/v2/content/port/BlockVisibilityPort.java#L9)。

## 7.5 审批覆盖精确表

`requiresApproval=true` 共 **20 个**：

| 类别 | 数量 | 动作 |
|---|---|---|
| 审批中心已覆盖 | 7 | `FORCE_REFUND`、`ESCROW_RELEASE`、`ORDER_FORCE_COMPLETE`、`ORDER_FORCE_CANCEL`、`ORDER_CLOSE`、`ARBITRATION_RULE`、`ARBITRATION_EXECUTE` |
| 审批中心未覆盖：跑腿/履约 | 12 | `RECEIPT_CODE_RESET`、`CONFIG_PUBLISH`、`CONFIG_ROLLBACK`、`ERRAND_DISPUTE_RESOLVE`、`ERRAND_RISK_MARK`、`ERRAND_RIDER_DEFAULT`、`ERRAND_RIDER_APPROVE`、`ERRAND_RIDER_SUSPEND`、`ERRAND_RIDER_DENY`、`ERRAND_RIDER_QUALIFY`、`ERRAND_RIDER_SERVICE_WINDOW`、`ERRAND_RIDER_SERVICE_ZONE` |
| 审批中心未覆盖：资金孤儿 | 1 | `BALANCE_ADJUST`（全仓无调用点） |

---

# 8. 权限、审批与安全

## 8.1 角色与权限

- 6 个角色：ANONYMOUS、STUDENT、MODERATOR、SCHOOL_ADMIN、PLATFORM_ADMIN、FINANCE_OPERATOR。
- 管理端 **49 个权限键、14 个分组**。
- 内置角色：平台管理员全部；校级管理员除全局安全/支付管理/协议发布；版主仅论坛；财务运营仅订单/资金/提现/导出/概况。
- 服务端强制在 `AdminPermissionInterceptor`，菜单隐藏只是展示层。

## 8.2 审批规则

- 审批中心覆盖二手/跑腿订单强操作 7 个动作。
- 有效期 24 小时；金额 ≥ ¥1000 双人复核；申请人不得自审；单次使用；动作/目标/金额逐字匹配；执行与业务同事务。
- 未覆盖 13 个 `requiresApproval` 动作：12 个跑腿/履约动作 + 1 个 `BALANCE_ADJUST`；其中 12 个跑腿动作的控制器只校验 `approvalId` 非空。

## 8.3 高危 MFA

- `HighRiskAction` 11 项：访问策略、认证审核/撤销、封禁/禁言、强制退款、会话吊销、凭据重置、角色授予、安全策略、IP 白名单。
- 实际调用覆盖身份/安全域；**强制退款无调用点；提现放款/驳回不在枚举**。
- 结论：资金出口的 MFA 口径不一致，需要 PM 拍板。

## 8.4 租户隔离与安全边界

- 租户来自 JWT，不信任请求体；跨校读取需显式 viewScope。
- 回调 IP 白名单 fail-closed；管理端 IP 白名单 prod 空表拒绝启动。
- CORS 关闭，要求同源；`X-Client-Version` 最低 2.0.0；严格 JSON 拒绝未知字段。
- **问题**：跨校红冲未校验原分录租户（P0-05）。

## 8.5 限流

- 关键档位：登录 5/分钟、验证码 3/秒、注册 1/秒、私信 30/分钟、发帖 10/分钟、评论 20/分钟、支付 10/分钟、退款 5/5 分钟、提现 3/10 分钟、管理写 20/分钟、导出 2/小时、AI 20/分钟、回调 5/秒。
- **限流存储故障时 fail-open**：Redis+DB 都不可用则放行；限流不是安全边界。
- 登录失败另 5 次/15 分钟锁定。

---

# 9. 资金与交易正确性

## 9.1 设计强项

- 双分录、不可变账本、账户按校/用户/平台、幂等键、CAS/行锁、事务边界。
- 二手担保轴与履约轴分离；跑腿付款/履约/结算三轴分离。
- 四方对账、补偿工单、退款重试、释放预占、资金负余额守卫。
- 支付回调验签、金额核对、收件箱去重、晚到支付处理。

## 9.2 已确认缺陷

- P0-02 跑腿售后双退。
- P0-03 退款在途仍重投骑手收益。
- P0-04 出款双出。
- P0-05 跨校红冲。
- P1-01 强制退款审批号当工单号。
- P1-02 二手退款队列失败无重投。
- P1-14 自助提现不可用。

## 9.3 必须实测

- 并发：两次售后裁决；裁决与结算扫描并发；强制退款与卖家同意退款并发；提现放款/驳回/对账三方。
- 微信沙箱：`ACCEPTED_ASYNC`、退款失败、晚到支付、回调重放。
- 对账：SETTLED/REJECTED/REVERSED 混合集差异判定。

---

# 10. 数据、隐私与合规

| 数据 | 口径 |
|---|---|
| 注销账号 | 软删，保留 3 年；无 hardDelete 入口 |
| 登录审计 | 180 天，可环境变量覆盖 |
| 私信 | 固定 90 天 |
| 跑腿证据 | 默认 180 天，按校配置 |
| 跑腿定位轨迹 | 到期匿名化 |
| 媒体 | 逻辑删除后 7 天；但代码无删除入口 |
| Outbox 已发布 | 14 天；DEAD/FAILED 永不自动清理 |
| 管理端 PII 读取 | 登录审计、私信、匿名揭示、骑手证件等落审计 |

**缺口**：

- 媒体删除链未闭环（P1-13）。
- 无身份证实名/人脸；无未成年人门禁。
- 无账号数据导出。
- 注销后手机号/微信永久占位（P1-10）。
- 无集中日志/数据访问审计平台。

---

# 11. 体验、国际化与可访问性

- 小程序 49 页；管理后台 62 路由；四语种；暗色模式；字号缩放。
- 页面普遍有 loading/empty/error/success/submitting 五态；列表用 cursor；写操作自动幂等键。
- 关键缺陷：通知类目空页死路（P1-11）；举报结果通知无结论（P1-12）；权限隐藏按钮只覆盖少数页面（P1-06/07/08）；管理端危险操作部分只有 `ElMessageBox.prompt`，无统一二次确认组件。
- 主包 2MB 限制：新增主包页面有构建失败风险，低频页面应放分包。
- 无障碍未验证：屏幕阅读器、键盘操作、对比度、焦点管理没有证据。
- 真机未验证：微信隐私授权、定位、支付、暗色、字号、WS 重连。

---

# 12. 业务运营维度

| 维度 | 现状 | 缺口/判断 |
|---|---|---|
| 收入 | 二手服务费/佣金、会员四档、跑腿费、活动票款、AI token 计费 | 二手费率默认 0 bps；广告位只有后台、无 C 端消费；收入闭环不完整 |
| 增长 | 积分、等级、签到、每日任务、邀请码/阶梯/排行榜 | 无优惠券、无活动投放、无用户分群/实验平台 |
| 供给 | 二手免费额度+会员加成；骑手入驻/等级/时段/区域 | 无智能派单、路径规划、骑手调度；卖家工具弱 |
| 信任 | 学生认证、评分、仲裁、内容审核、审计 | 无实名/人脸、无保险/保障金、无卖家保证金 |
| 客服 | 反馈工单、微信客服二维码、举报结果 | 无 CSAT/SLA 证据；举报结果通知不闭环 |
| 风控 | 风险等级、SLA、限流、IP 白名单、MFA | 审批/MFA 覆盖不一致；跨校红冲边界缺口 |
| 数据分析 | 看板、留存、运营报表、CSV 导出 | 无漏斗、无 cohort 细分、无实验平台 |

**PM 判断**：功能面足够支撑“校园社区+二手+跑腿”的基本盘，但“收入闭环、供给效率、信任保障”还达不到头部平台。

---

# 13. 非功能维度

| 维度 | 现状 | 结论 |
|---|---|---|
| 性能 | cursor 分页、索引、缓存、连接池 | 无目标数据量下的 p95/慢 SQL/压测证据 |
| 安全 | JWT、MFA、IP 白名单、限流、严格 JSON、CORS 关闭 | 审批/MFA 覆盖缺口；限流存储故障 fail-open |
| 合规 | 隐私政策、PII 加密、审计、注销 | 媒体删除不闭环、无实名/未成年、无数据导出 |
| 可访问性 | 字号缩放、暗色、四语种 | 无屏幕阅读器/键盘/对比度审计 |
| 可观测 | 指标、告警、健康检查、结构化日志 | 无分布式 tracing、无集中日志 |
| 恢复 | 备份脚本、恢复演练入口 | 本轮未实测；需 RTO/RPO 证据 |
| 国际化 | zh-CN/zh-TW/en-US/ja-JP | en/ja 母语审校仍是 backlog |
| 兼容性 | Node 22、Java 21、Taro 4.3、Vue 3.5 | 大版本升级不建议；Taro patch/Java 25 有联动风险 |

---

# 14. 运维与发布就绪

| 项 | 状态 |
|---|---|
| prod/staging 能力矩阵 | **fail-closed**：搜索、存储、病毒扫描、AI、认证材料、支付、回调验签、缓存、所有通知渠道、Rabbit 任一未配齐就拒绝启动 |
| 管理端 IP 白名单 | prod 空表拒绝启动，需先播种 |
| 小程序 AppID | `touristappid` 占位，不能发布 |
| 微信支付/转账 | 需商户号、证书、APIv3 Key、回调域名、收款人 openid |
| K8s | 需 Prometheus Operator CRD；只读根文件系统需 `/tmp` |
| 数据库 | 固定 Asia/Shanghai + READ_COMMITTED |
| 观测 | 指标/告警/健康强；无 tracing/集中日志 |
| 备份/恢复 | 有脚本与演练入口，未在本轮实测 |
| 发布结论 | **P0 修复前 NO-GO；外部能力未配齐时 staging/prod 起不来** |

---

# 15. 行业对标

| 维度 | 现有 | 对标头部还缺 | 判定 |
|---|---|---|---|
| 账号安全 | MFA、会话、IP 白名单、审计 | 短信/邮箱 OTP、账号恢复、实名/未成年、数据导出 | 接近但未达 |
| 社区 | 内容类型、审核、话题、投票、组局、匿名、搜索 | 真个性化推荐/实验、视频、群组、创作者分析 | 广度强，推荐弱 |
| 二手 | 担保、仲裁、费用、会员、信用分 | 物流轨迹、优惠券、分期、保险、卖家工具、筛选 | 核心强，周边弱 |
| 跑腿 | 状态机、SLA、证据、骑手分层、结算 | 智能派单/路径、保险、异常自动化、收益明细 | 核心强，效率弱 |
| 资金 | 双分录、四方对账、补偿、审批框架 | 用户提现/钱包消费、发票、多币种、出款状态机 | 账务强，出口弱 |
| 治理 | RBAC、审计、敏感读留痕 | 审批全覆盖、资金 MFA、提现四眼、权限矩阵测试 | 框架强，执行弱 |
| 运维 | 指标/告警/备份/K8s | tracing、集中日志、容量/混沌/性能证据 | 可观测缺口 |
| 体验/合规 | 四语种、暗色、字号 | 无障碍、离线、真机矩阵、媒体删除、数据导出 | 未验证 |

**结论**：功能广度接近成熟平台；成熟度不是行业一流。P0/P1 修完 + 外部证据补齐后，才可重新评级。

---

# 16. 风险登记册

| ID | 风险 | 概率 | 影响 | 建议 owner | 处置 |
|---|---|---|---|---|---|
| R1 | 定时帖编辑绕过审核发布违规内容 | 中 | 极高（合规/下架） | 内容/后端 | P0-01 修 |
| R2 | 跑腿售后重复退款 | 中 | 极高（资金） | 跑腿/资金 | P0-02 修 |
| R3 | 退款在途仍重投骑手收益 | 中 | 极高（资金） | 跑腿/资金 | P0-03 修 |
| R4 | 出款受理后被驳回/解冻导致双出 | 中 | 极高（资金） | 资金 | P0-04 修 |
| R5 | 跨校红冲 | 低-中 | 极高（租户/资金） | 资金/安全 | P0-05 修 |
| R6 | 审批单可被随机 UUID 冒充 | 高 | 高（治理/审计） | 平台/安全 | P1-03/04 修 |
| R7 | 强制退款/提现无 MFA | 中 | 高 | 安全/资金 | P1-05 修 |
| R8 | 权限键漂移导致菜单可见但 403 | 高 | 中 | 管理端 | P1-06/07/08 修 |
| R9 | 注销后不能重注册 | 高 | 中（合规/体验） | 身份 | P1-10 决策 |
| R10 | 媒体删除不闭环 | 高 | 中-高（合规/成本） | 平台/合规 | P1-13 修 |
| R11 | 生产能力矩阵未配齐导致起不来 | 高 | 高（发布） | 运维 | 发布前逐项配置 |
| R12 | AppID/支付材料未就绪 | 高 | 高（发布） | 产品/运维 | 发布前补齐 |
| R13 | 无 tracing/IT/E2E 证据 | 高 | 中-高 | 工程 | 发布前补证据 |

---

# 17. PM 决策台账

| 决策 | 选项 | 建议 | 不决策的后果 |
|---|---|---|---|
| D1 自助提现是否首发 | 首发修通 / 首发关闭 | **首发关闭或明确“暂不可用”**，修通后再开 | 用户看到可提现但必 503，投诉/信任受损 |
| D2 审批中心覆盖范围 | 只资金 / 全部 requiresApproval | **全部覆盖**，或删掉假标记 | 审计里全是自由文本，四眼审批形同虚设 |
| D3 资金出口是否强制 MFA | 是 / 否 | **是**：强制退款、提现放款/驳回 | 一个管理员口令即可动钱 |
| D4 注销后能否重注册 | 允许 / 永久禁止 | **允许在保留期后重新注册**，或明确公告 | 手机号/微信被永久占用，合规与体验双输 |
| D5 媒体删除承诺 | 删字节 / 仅逻辑删 / 桶生命周期 | **明确写进隐私政策并实现一条** | 删除帖子不删图片，合规风险 |
| D6 首发外部能力清单 | 全量 / 子集 | **列出首发子集并配置 `FEIGE_V2_REQUIRED_CAPABILITIES`** | prod/staging 起不来或能力假装可用 |
| D7 广告位/课表/骑手明细 | 首发做 / 延后 | **延后并隐藏入口**，不要留“看起来有”的壳 | 运营配置了但 C 端无消费，假闭环 |
| D8 对外“行业一流”表述 | 现在说 / 修完再说 | **修完 P0+P1 并补证据再说** | 一次资金/合规事故会推翻全部信任 |

---

# 18. PM 验收矩阵

| # | 场景 | 期望 | 当前 |
|---|---|---|---|
| 1 | 定时帖过审后、到点前编辑并命中敏感词 | 必须重审，不得到点发布 | **不通过** |
| 2 | 售后裁决支持用户后，退款未回执再开争议并再裁决 | 只允许一笔在途退款 | **不通过** |
| 3 | 跑腿退款在途 + 结算扫描 | 不得给骑手重投收益 | **不通过** |
| 4 | 微信出款 ACCEPTED_ASYNC 后管理员驳回 | 不得解冻/可再提 | **不通过** |
| 5 | 强制退款失败后重试 | 同一审批/工单可安全重放 | **不通过** |
| 6 | 二手退款命令队列失败后等待自动扫描 | 有重投出口 | **不通过** |
| 7 | 跑腿收货码重置/骑手审批/配置发布提交随机 UUID | 必须拒绝或绑定真实审批单 | **不通过** |
| 8 | 强制退款、提现放款未绑 MFA 的管理员 | 资金出口必须二次因子 | **不通过** |
| 9 | 自定义角色仅 `miniapp.pages` | 菜单与发布权限一致 | **不通过** |
| 10 | 自定义角色仅 `security.policy` | 页面无 403 段或隐藏白名单 | **不通过** |
| 11 | 陌生私信发起方调用 `request-accept` | 403/拒绝 | **不通过** |
| 12 | 举报裁决成立/驳回 | 举报人收到明确结论+理由 | **不通过** |
| 13 | 删除带图帖子/注销账号 | 图片字节按承诺删除 | **不通过** |
| 14 | 通知类目首屏空但 hasMore | 可继续加载 | **不通过** |
| 15 | 配置 payout 后 capability + POST | 两者同源 | **不通过** |
| 16 | 生产/预发启动 | 外部能力配齐后正常启动；缺项明确拒绝 | 条件 |
| 17 | 微信真机登录/支付/WS | 全链可用 | 未验证 |
| 18 | 备份恢复/停写/滚动发布 | 有证据 | 未验证 |

---

# 19. Release Gate 证据矩阵

| 判据 | 证据 | 命令/负责方 |
|---|---|---|
| P0-01 定时帖编辑不发布 | 单测 + 集成测试 | 后端内容组；`mvn -Pintegration` |
| P0-02 售后只退一笔 | 重复裁决/并发测试 | 跑腿+资金；Testcontainers |
| P0-03 退款在途不重投收益 | 退款在途 + 结算扫描测试 | 跑腿+资金 |
| P0-04 出款不双出 | 微信沙箱 ACCEPTED_ASYNC + 驳回/对账 | 资金+支付 |
| P0-05 跨校红冲被拒 | 跨租户红冲集成测试 | 资金+安全 |
| 审批/MFA 覆盖 | 随机 UUID 拒绝 + 未绑 MFA 拒绝 | 平台+安全 |
| 权限矩阵 | 5 个自定义角色逐页 E2E | 管理端 |
| 媒体删除 | 删除帖子/注销后对象不存在 | 平台+存储 |
| 生产启动 | 能力矩阵全真配置后启动成功 | 运维 |
| 支付回调 | 微信/天阙沙箱验签+重放 | 资金 |
| WS 多副本 | 双副本跨实例路由 | 后端 |
| 小程序真机 | 登录/支付/WS/通知/暗色/字号 | 小程序 |
| 恢复 | 备份恢复 RTO/RPO | 运维 |
| 观测 | 告警送达/看板/关键指标 | 运维 |

---

# 20. 修复路线

## 20.1 第一批：P0 止血（不修不能上线）

1. 定时帖编辑清旧审核 + 机审阻断发布。
2. 售后裁决增加 `pendingRefundTicket == null` 守卫。
3. `SETTLEMENT_SUBMIT` completed 分支增加 `paymentState != REFUND_REQUESTED` 守卫。
4. 出款状态机：受理后不可驳回/解冻；同步成功账本失败不得直接解冻。
5. 跨校红冲：校验原分录租户与工单绑定，红冲后推进工单。
6. 每条补一个可复现测试：单测 + Testcontainers 集成。

## 20.2 第二批：P1 治理与联动

7. 强制退款拆出独立 `refundTicketId`，审批单只做审批。
8. 二手退款队列失败重投出口。
9. 审批中心覆盖全部 `requiresApproval` 动作，或删除假标记；统一校验审批单存在/通过/匹配/未使用。
10. 强制退款、提现放款接 MFA。
11. 权限键对齐 + 自定义角色权限矩阵测试。
12. DM `request-accept` 只允许接收方。
13. 通知类目空页继续翻页；举报结果通知带结论/理由。
14. 媒体删除入口/级联或明确保留策略。

## 20.3 第三批：完善度/对标

15. 自助提现或明确“首发不开放”。
16. 广告位 C 端消费、课程课表/课件、骑手收益明细。
17. 推荐权重/个性化、物流轨迹、优惠券/发票等按产品优先级排。
18. tracing/集中日志/性能与恢复证据。

## 20.4 Release Gate

- [ ] P0-01～P0-05 修复，单测 + 集成测试通过。
- [ ] P1 治理项修复，或 PM 书面风险接受。
- [ ] Docker 集成测试全绿，Surefire 报告无 skipped 疑点。
- [ ] 微信支付/退款/转账沙箱端到端。
- [ ] 双副本 WS + RabbitMQ 路由实测。
- [ ] 小程序真机：登录/隐私/支付/WS/通知/暗色/字号。
- [ ] 管理端权限矩阵 E2E：5 个自定义角色逐页。
- [ ] 生产/预发能力矩阵全部真配置后成功启动。
- [ ] 管理端 IP 白名单已播种。
- [ ] 小程序 AppID/隐私指引/合法域名已配置。
- [ ] 备份恢复、停写闸门、K8s 滚动演练有证据。
- [ ] 对外文案不再写“零 bug/完善”，改为“P0 已清、P1 有清单”。

---

# 21. 未验证边界

1. 真实微信 `jscode2session`、手机号解密、`msg_sec_check`、订阅消息模板。
2. 微信支付/退款/商家转账沙箱的异步状态与回调重放。
3. 双副本 WS + RabbitMQ 跨实例路由。
4. MySQL 8.4 并发下的 P0-02/P0-03/P0-04 行锁/事务行为。
5. 小程序真机：主包 2MB、隐私授权、定位、支付、暗色、字号。
6. 管理端权限矩阵 E2E。
7. 目标数据量下的性能/容量/慢 SQL。
8. 备份恢复、停写闸门、K8s 滚动、Alertmanager 送达。
9. 四语种母语审校、无障碍。
10. 生产/预发外部能力矩阵真实启动。

---

# 22. 附录

## A. API 面分布

`admin` 194、`secondhand` 51、`errand` 37、`auth` 20、`dm` 17、`contents` 15、`users` 15；`favorites/notifications/addresses/activities` 各 6；`verifications/media/invites` 各 5；`comments/withdrawals/courses/me` 各 4；`wallet/payments/search/ai/rewards` 各 3；`topics/follows/notification-preferences/profile-privacy/callbacks/feedback/health` 各 2；`reports/feed/notification-subscriptions/refunds/mini-program/campuses/account-appeals/agreements/announcements/boards/ratings/ws/forum-settings/nav-config/contact-support/client/lowcode/tasks` 各 1。

## B. 小程序 49 页

主包 25：feed、dm-list、profile、auth、school-switch、content-detail、publish、topics、topic-feed、chat、user-profile、lowcode、editor-preview-v3、settings、my-posts、notification-settings、subscribe-manage、agreement、growth、tasks、rewards、feedback、help、reports、appeal。  
分包 24：secondhand-order、offers、invite、errand-order、errand-publish、listing-publish、rider-onboarding、rider-earnings、membership、wallet、wallet-withdraw、withdrawals、address-book、notifications、campus、course、favorites、search、dm-new、follows、followed-sellers、browse-history、security、admin-orders。

## C. 后台路由 62 条

概况、看板、运营报表；账号安全/登录日志/安全策略；用户/角色/内容/媒体/举报/论坛设置/敏感词/广告位/话题/订单/审批/资金流水/补偿/跑腿/救援/风险/区域/骑手/收益/跑腿设置/二手设置/审核/佣金对账/用户档案/类目/仲裁/认证/页面发布/编辑器/AI/公告/导航/客服/反馈/评价申诉/积分商城/提现/课程/板块/活动/审计/客户端错误/访问策略/支付/校区/Feed/开关/协议/通知渠道/推送/收件箱。

## D. 默认参数

Access 15 分钟、Refresh 30 天、会话 60 天、认证 365 天、待审 14 天、注销保留 3 年；审批 24 小时、¥1000 双人；二手免费 4 件、会员 8/20/30/68 元、IM 90 天、费率默认 0；跑腿手机号 0–1440 分钟、自动完结 1–720 小时、收货码 3–10 次、售后 0–30 天、证据默认 180 天；媒体 200MB/2GB/50GB/10 分钟/7 天/1 亿像素；分页上限 100；提现最小 ¥1。

## E. 限流档位

登录 5/分钟、验证码 3/秒、找回 5/分钟、微信登录 5/分钟、注册 1/秒、私信 30/分钟、发帖 10/分钟、搜索 1/秒、Feed 2/秒、评论 20/分钟、表态 1/秒、举报 10/分钟、支付 10/分钟、退款 5/5 分钟、提现 3/10 分钟、管理读 2/秒、管理写 20/分钟、导出 2/小时、AI 20/分钟、回调 5/秒。

## F. 复跑命令

```bash
cd server-v2 && mvn -B -ntp clean test
cd server-v2 && mvn -B -ntp -Pintegration test        # 需要 Docker
cd server-v2 && mvn -B -ntp -Pci verify -DskipTests
pnpm api:generate && pnpm type-check && pnpm test
node scripts/v2/check-contract-sync.mjs
node scripts/v2/check-v2-migrations.mjs
node scripts/v2/check-gate-runtime.mjs --json
node scripts/v2/payment-sandbox-harness.mjs           # 支付沙箱
node scripts/v2/recovery-drill.mjs                    # 恢复演练
```

---

# 最终判定

**这不是一份“已经完善”的系统，而是一份“功能面很全、账务骨架强、但售后/出款/审批/媒体生命周期仍有硬缺陷”的候选版。**  
PM 审查时建议把本报告当作 **风险登记册 + 验收基线**，而不是“功能宣传册”。P0 修复前，任何“零 bug、可上线、行业一流”的表述都不成立。
