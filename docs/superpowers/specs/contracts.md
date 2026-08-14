# 质量闭环修复 — 契约文档

> 工程师 P3（契约与门禁负责人）维护  
> 最后更新: 2026-08-12

---

## 1. 断链决策登记

### 1.1 已修复断链（本次 P3-01 闭环）

| 编号 | 断链描述 | 影响范围 | 决策方案 | 修复状态 |
|------|---------|---------|---------|---------|
| CL-01 | `socialFeatureApi.blindBoxRecords` 调用 `/v1/social/blind-box/records`，后端仅有用户端 `/v1/social/blind-box/record` | `blind-box.vue` | 盲盒功能已整体下线（P8移除），前端调用与视图一并删除 | ✅ 已修复 |
| CL-02 | `socialFeatureApi.sevenDayRecords` 调用 `/v1/social/seven-day/records`，后端无管理端列表接口 | `seven-day.vue` | 方案B: 视图改为占位"功能暂未上线" | ✅ 已修复 |
| CL-03 | `socialFeatureApi.cancelSevenDayMatch` 调用 `/v1/social/seven-day/{id}/cancel`，后端为 `/v1/social/seven-day/quit` | `seven-day.vue` | 随 CL-02 一并移除 | ✅ 已修复 |
| CL-04 | `clockInApi` 全部端点与后端 `ClockInController` 路径不匹配，且无实际调用方 | modules.ts / index.ts | 移除死代码 | ✅ 已修复 |
| CL-05 | `activityOwnerApi` 后端无对应 Controller，前端无实际调用方 | modules.ts / index.ts | 移除死代码 | ✅ 已修复 |
| CL-06 | `checkRecordApi` 后端无对应 Controller，前端无实际调用方 | modules.ts / index.ts | 移除死代码 | ✅ 已修复 |

### 1.2 已知历史断链（非本次引入，登记跟踪）

| 编号 | 断链描述 | 影响范围 | 备注 |
|------|---------|---------|------|
| H-01 | ~~`miniAppApi` 全部端点 (`/v1/admin/mini-app/*`) 后端无 Controller~~ | `settings.vue`, `decoration.vue`, `usePageEditor.ts` | ✅ 已修复: 补建 `MiniAppController.java`，13 个端点全部对账通过。 |
| H-02 | ~~`operationApi.signupDelete` 调用 `DELETE /v1/operation/signup/{id}`，后端 OperationController 无 DELETE 映射~~ | `clock-in.vue`, `signup.vue` | ✅ 已修复: OperationController 补建 DELETE `/signup/{activityId}` 接口，含权限校验。 |
| H-03 | `pageBuilderApi` 发布/版本相关端点未在后端 PageBuilderController 中实现 | page-builder 模块 | 历史遗留，页面版本功能已在方案B中撤回。 |

---

## 2. API 路由契约

### 2.1 前端 → 后端 端点对账规则

前端 `apps/admin/src/api/modules.ts` 中每个 API 模块的 URL 必须在后端 Controller 中有对应的 `@RequestMapping` + HTTP method 映射。

**对账方法**: `scripts/check-api-route-sync.mjs`（S-01 门禁）

### 2.2 新增 API 端点清单（本次变更）

| API 模块 | 端点 | HTTP Method | 后端 Controller | 状态 |
|---------|------|------------|----------------|------|
| `announcementApi` | `/v1/announcement/list` | GET | AnnouncementController | ✅ |
| `announcementApi` | `/v1/announcement/create` | POST | AnnouncementController | ✅ |
| `announcementApi` | `/v1/announcement/{id}` | PUT | AnnouncementController | ✅ |
| `announcementApi` | `/v1/announcement/{id}/publish` | POST | AnnouncementController | ✅ |
| `announcementApi` | `/v1/announcement/{id}` | DELETE | AnnouncementController | ✅ |
| `walletApi.withdraw` | `/v1/wallet/withdraw` | POST (body) | WalletController | ✅ FE-003修复: params→body |
| `socialFeatureApi.sevenDayInfo` | `/v1/social/seven-day/info` | GET | SocialFeatureController | ✅ |

---

## 3. SSE / WebSocket 事件契约

### 3.1 事件常量定义

三端（admin / mini-program / server）共享的事件类型枚举：

| 事件类型 | 值 | 发送方 | 接收方 | 说明 |
|---------|---|--------|--------|------|
| CHAT_MESSAGE | `chat_message` | 后端 ChatWebSocketHandler | 前端 WS 客户端 | 新聊天消息推送 |
| REMIND | `remind` | 后端 RemindWebSocketHandler | 前端 WS 客户端 | 通知提醒推送 |
| SYSTEM_NOTICE | `system_notice` | 后端 WebSocketPushService | 前端 WS 客户端 | 系统公告推送 |

### 3.2 Outbox 通知写入契约

后端发送通知时须遵循以下流程：
1. 写入 `outbox` 表（保证原子性）
2. 通过 WebSocket 实时推送
3. 标记 `outbox.delivered = true`

前端接收 WS 消息后须调用 `/v1/remind/read` 确认已读。

---

## 4. ESLint 压制基线契约

### 4.1 基线管理规则

- 基线文件: `eslint-baseline.json`
- 初始化: `node scripts/regression-guard.mjs --init-baseline`
- 基线只允许递减，不允许递增
- 每次提交前运行 `node scripts/regression-guard.mjs` 检查

### 4.2 当前基线状态

| 日期 | 基线数量 | 变更原因 |
|------|---------|---------|
| 2026-08-12 (init) | 38 | 初始基线建立 |

---

## 5. 门禁检查脚本契约

| 脚本 | 门禁编号 | 检查内容 | 模式 | 状态 |
|------|---------|---------|------|------|
| `check-api-route-sync.mjs` | S-01 | API 路由前后端对账 | 阻断 | ✅ |
| `check-pii-masking.mjs` | S-07 | PII 脱敏检查 | 报告→阻断 | 待 P1 修复 |
| `regression-guard.mjs` | S-12 | ESLint 压制基线检查 | 阻断 | ✅ |
| `check-html-sanitizer.mjs` | S-08 | HTML 净化检查 | 报告→阻断 | 待 P1 修复 |
| `check-sse-coverage.mjs` | S-03 | SSE 事件覆盖对账 | 报告 | 待建 |

---

## 6. JWT 安全契约

### 6.1 强制环境变量检测

后端 `JwtUtils.java` 须在启动时检查以下环境变量：
- `JWT_SECRET`: JWT 签名密钥（不少于 32 字节）
- `JWT_ACCESS_EXPIRATION`: AccessToken 过期时间
- `JWT_REFRESH_EXPIRATION`: RefreshToken 过期时间

缺失时 `throw new Error`，应用启动失败。

### 6.2 Token 版本校验

AccessToken 须包含 `ver` 字段，当前版本为 `1`。版本不匹配时返回 401。

---

## 7. P4 任务契约（IM/举报/积分/认证/运营域）

### 7.1 T4.3 — IM WebSocket 端点契约

**端点**: `ws://host/ws/chat`

**鉴权方式**（握手阶段由 `JwtHandshakeInterceptor` 校验，未鉴权连接被拒绝 HTTP 401）:
- `Authorization: Bearer <token>` 请求头（推荐）
- `Sec-WebSocket-Protocol: Bearer <token>` 子协议头（小程序兼容）

**消息协议**:

| 方向 | type | 字段 | 说明 |
|------|------|------|------|
| C→S | `send` | `receiverId`, `content` | 发送消息 |
| S→C | `message` | `messageId`, `senderId`, `content`, `timestamp` | 接收新消息 |
| C→S | `read` | `chaterId` | 标记会话已读 |
| C→S | `ping` | — | 客户端心跳 |
| S→C | `pong` | — | 心跳响应 |
| S→C | `heartbeat` | — | **T4.3新增**: 服务端30s主动保活 |
| S→C | `error` | `message` | 错误通知 |
| S→C | `blocked` | `message` | 被拉黑通知 |

**重连策略**: 客户端指数退避重连（1s→2s→4s→8s→16s，上限30s），重连后服务端自动投递离线消息（Redis缓冲，TTL 7天，上限100条）。

**连接数上限**: 10000（超出返回 CloseStatus.POLICY_VIOLATION）。

### 7.2 T4.4 — 举报处置契约

**端点**:

| 路径 | Method | 说明 | 权限 |
|------|--------|------|------|
| `/v1/inform/submit` | POST | 提交举报 | 登录用户 |
| `/v1/inform/list` | GET | 我的举报列表 | 登录用户 |
| `/v1/inform/page` | GET | 举报列表（分页，支持state/schoolId过滤） | ROLE_ADMIN |
| `/v1/inform/{informId}/handle` | POST | 处理举报（state=1成立+下架, state=2驳回） | ROLE_ADMIN |

**处置联动**: 举报 `state=1`（成立）且 `isContent=1`（帖子举报）时，自动联动 `ContentService.updateContentState(contentId, 2)` 下架内容。

**状态机**: `0=待处理 → 1=已处理(成立) / 2=已驳回`，CAS 原子更新防并发重复处理。

### 7.3 T4.5 — 积分规则契约

**规则表**（服务端硬编码，客户端无法篡改）:

| actionType | 含义 | 分值 | 幂等策略 |
|------------|------|------|---------|
| 1 | 发帖 | 10 | 同目标幂等 |
| 2 | 评论 | 5 | 无 |
| 3 | 被赞 | 2 | 同目标幂等 |
| 4 | 每日活跃 | 1 | 同日幂等 |
| 5 | 被关注 | 3 | 同目标幂等 |
| 6 | 签到 | 活动配置值 | 同日幂等 |
| 7 | 兑换 | -传入值 | CAS扣减 |
| 8 | 支付返积分 | 传入值 | 无（传入值>0） |
| 9 | 邀请新用户 | 20 | 同目标幂等 |

**公开接口**（无 addScore 端点，积分变动仅由系统内部触发）:

| 路径 | Method | 说明 |
|------|--------|------|
| `/v1/score/records` | GET | 积分记录（分页） |
| `/v1/score/balance` | GET | 查询余额 |

### 7.4 T4.6 — 认证审核契约

**端点**:

| 路径 | Method | 说明 | 权限 |
|------|--------|------|------|
| `/v1/admin/certification/list` | GET | 认证申请列表（分页，支持schoolId/state过滤） | ROLE_ADMIN |
| `/v1/admin/certification/{id}` | GET | 认证详情 | ROLE_ADMIN |
| `/v1/admin/certification/{id}/approve` | POST | 审核通过 | ROLE_ADMIN |
| `/v1/admin/certification/{id}/reject` | POST | 审核驳回（可选reason参数） | ROLE_ADMIN |

**状态机**: `0=待审核 → 1=已通过 / 2=已拒绝`，CAS 原子更新防并发双重审核。

### 7.5 T4.7 — 运营配置 CRUD 契约

**端点**:

| 路径 | Method | 说明 | 权限 |
|------|--------|------|------|
| `/v1/operation/config/list` | GET | 配置列表（可选schoolId） | ROLE_ADMIN |
| `/v1/operation/config/{configKey}` | GET | 配置详情 | ROLE_ADMIN |
| `/v1/operation/config/save` | POST | 保存/更新配置（configKey, configValue, schoolId, description） | ROLE_ADMIN |
| `/v1/operation/config/{configKey}` | DELETE | 删除配置 | ROLE_ADMIN |

**存储**: 沿用 `bbs_bbsconfig` 表，配置优先级: 学校级 > 全站默认(schoolId=0)。
