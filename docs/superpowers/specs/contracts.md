# 质量闭环修复 — 契约文档

> 工程师 P3（契约与门禁负责人）维护  
> 最后更新: 2026-08-12

---

## 1. 断链决策登记

### 1.1 已修复断链（本次 P3-01 闭环）

| 编号 | 断链描述 | 影响范围 | 决策方案 | 修复状态 |
|------|---------|---------|---------|---------|
| CL-01 | `socialFeatureApi.blindBoxRecords` 调用 `/v1/social/blind-box/records`，后端仅有用户端 `/v1/social/blind-box/record` | `blind-box.vue` | 方案B: 视图改为占位"功能暂未上线" | ✅ 已修复 |
| CL-02 | `socialFeatureApi.sevenDayRecords` 调用 `/v1/social/seven-day/records`，后端无管理端列表接口 | `seven-day.vue` | 方案B: 视图改为占位"功能暂未上线" | ✅ 已修复 |
| CL-03 | `socialFeatureApi.cancelSevenDayMatch` 调用 `/v1/social/seven-day/{id}/cancel`，后端为 `/v1/social/seven-day/quit` | `seven-day.vue` | 随 CL-02 一并移除 | ✅ 已修复 |
| CL-04 | `clockInApi` 全部端点与后端 `ClockInController` 路径不匹配，且无实际调用方 | modules.ts / index.ts | 移除死代码 | ✅ 已修复 |
| CL-05 | `activityOwnerApi` 后端无对应 Controller，前端无实际调用方 | modules.ts / index.ts | 移除死代码 | ✅ 已修复 |
| CL-06 | `checkRecordApi` 后端无对应 Controller，前端无实际调用方 | modules.ts / index.ts | 移除死代码 | ✅ 已修复 |

### 1.2 已知历史断链（非本次引入，登记跟踪）

| 编号 | 断链描述 | 影响范围 | 备注 |
|------|---------|---------|------|
| H-01 | `miniAppApi` 全部端点 (`/v1/admin/mini-app/*`) 后端无 Controller | `settings.vue`, `decoration.vue`, `usePageEditor.ts` | 历史遗留，前端有容错 try-catch，功能降级为空数据。待后端补建后联调。 |
| H-02 | `operationApi.signupDelete` 调用 `DELETE /v1/operation/signup/{id}`，后端 OperationController 无 DELETE 映射 | `clock-in.vue`, `signup.vue` | 历史遗留，A5修复时新增。后端需补建删除接口。 |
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
