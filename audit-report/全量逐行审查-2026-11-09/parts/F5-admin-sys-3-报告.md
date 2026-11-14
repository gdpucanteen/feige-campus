# F5-admin-sys-3 前端外壳与系统管理页 逐行审查报告（L1）

> 审查范围：`apps/admin/src`（外壳 + `apps/admin/src/v2/views` shared 工具层 + users/roles/security/verification-review/report-review/ratings/topic/page-release/push/login-logs + page-editor-v3 文档核心），40 文件 / 15,587 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）
> 切片 ID：F5-admin-sys-3（wave1 前端代理）

## 1. 结论摘要
- 覆盖：清单 40 文件，完整读 40，部分读 0，未读 0（行数合计 15,587，与清单一致）。
- 发现：**P0 0 / P1 0 / P2 2 / P3 4**；处置 A 3 / B 3 / C 1（C 类见 §9）。
- 一句话判断：系统管理与外壳层**前端守卫相当扎实**（权限显隐、OTP 第二因子、乐观锁、fail-closed 能力缺口、五态列表机、COW 撤销栈都在位），不阻断上线；唯一需要上线前拍板的是「广播推送」这个批量消息动作前端没有第二道权限/复核闸，以及角色写是否要第二因子待服务端确认。

## 2. 最致命的 3 条（带 file:line）
1. **[F5-P2-001] `apps/admin/src/v2/views/push/index.vue:197-221`** —— 对 ALL 用户群发推送的发送按钮，整页未做任何客户端权限显隐（对比 users/roles 都用 `hasPermission()`）。批量消息是高风险动作，前端零第二道闸，只能靠路由/菜单与服务端。
2. **[F5-P2-002] `apps/admin/src/v2/views/shared/useExportJob.ts:71-81`** —— 导出轮询满 2 分钟（40×3s）后无条件 `onTerminal`，但遇仍在 QUEUED/RUNNING 的任务三分支都不命中，于是静默停轮询、无提示、不自动下载。大导出用户会以为没反应。
3. **[待确认 C，§9] `apps/admin/src/v2/views/roles/index.vue:508-537` 与 `users/index.vue:282-304`** —— 角色 CRUD 与「指派角色」弹窗**前端不收集 OTP/MFA 码**。角色授予是真正的提权向量；服务端是否强制第二因子本切片无法证实，需后端切片/真机确认。

## 3. 逻辑正确性判读（前端 3.2 口径）
- **权限显隐**：users 页 `canIssueRoles` 默认 `ref(false)`（users:804，最小权限，取不到 /auth/me 时按住）、`canAssignRoles`/`canGrantVerification`/`canViewDm` 均按权限键显隐；roles 页 `canManageRoles`（roles:341）。本人动作（封禁/禁言）对 self 一律禁用并 tooltip 说明。**但 push 页零权限判断**（F5-P2-001）。
- **越权/提权**：角色编辑权限集由服务端强制「⊆ 操作者本人有效权限」并 403 点名键（roles:309,532）；用户指派服务端防提权（users:270 注释）；LIVE_ACTIONS 里只有 GRANT_MODERATOR 标 platformOnly 锁校级管理员，回收不锁（注释给了 E2E 依据）。**前端隐藏≠授权**，这些都有服务端兜底说明，口径诚实。
- **双人复核**：users 写回执识别 `state === 'PENDING_APPROVAL'` 并显示「待二次审批」（users:1015），承认服务端存在双人复核闸。
- **第二因子**：users 处置、verification-review、security/policy 均收 OTP；verification-review 注释钉住「未绑 MFA 直接 403 AUTH_MFA_REQUIRED」（verification:171-173）。**角色写不收 OTP 是唯一缺口（§9）**。
- **并发/防重**：`useCursorList.runAction` 把整页置 submitting 并与 loading 分离（useCursorList:172-184）；代次守卫防「慢网改筛选把旧条件那一页追加到新结果尾部」（useCursorList:96-132）。verification-review 用 expectedVersion 乐观锁且缺 version 时 fail-closed（verification:164-166）。
- **失败态/降级**：`errors.ts` 只按契约 code 分支、绝不在前端按 message 判断；CAPABILITY_NOT_CONFIGURED 走 capability 文案、409 冲突只给建议不谎称「列表已刷新」（errors:146-165）。SMS 未接线的重置凭据按钮渲染但禁用并给真实原因（capability:43-60），fail-closed 不假成功。
- **金额**：时间线 fee/price 后端已是 decimal 元，`amountText` 用 `¥${value.toFixed(2)}`（users:1321）展示；列表/导出金额走 `formatMoneyMinor`（分单位）。本切片无金额计算/入账，纯展示。
- **PII**：DM 会话方/发送方 ID 只取前 8 位（users:588,620）；手机号/昵称走 `maskedOrDash`；凭证签名 URL 短时有效、明确不进日志（verification:277）。
- **401/403 跳转**：`errors.ts` 把 ACCESS_DENIED/TOKEN_EXPIRED 归类为 auth，但**真正的跳登录/refresh 逻辑在 `api/client.ts`（切片外）**；vite-env.d.ts 声明了 RouteMeta.roles 但**路由守卫本体在 src/router（切片外）**。本切片无法判 401/403 处置是否正确，记 §9。

## 4. 功能完备性缺口（「能不能上线做生意」）
| 缺口 | 影响 | 工作量 | 上线前必须 |
|------|------|--------|-----------|
| push 广播前端无权限/复核闸（F5-P2-001） | 批量消息可被任意可达路由的管理员触发 | 0.5 人日 | 是（若开放该菜单） |
| 导出长任务静默停轮询（F5-P2-002） | >2min 导出无自动下载、无提示 | 0.5 人日 | 否（有导出记录抽屉兜底） |
| 角色写第二因子未确认（§9） | 提权动作缺第二道闸的可能 | 待后端 | 是（若服务端未强制） |

## 5. findings 明细
- **F5-P2-001** push/index.vue:197-221 —— 广播发送无客户端权限门禁。建议：确认服务端对 POST /admin/push-tasks 强制权限键+菜单隐藏；如属高危则补二次确认/MFA。处置 B。
- **F5-P2-002** useExportJob.ts:71-81 —— 轮询到期遇非终态静默停摆。建议：到期仍 QUEUED/RUNNING 时继续轮询或提示「仍在生成，请到导出记录查看」。处置 A。
- **F5-P3-003** push/index.vue:287-300 —— 历史列表无游标分页。处置 A。
- **F5-P3-004** push/index.vue:184-210 —— dry-run 与发送两次 POST，确认人数可能过期。处置 B。
- **F5-P3-005** roles/index.vue:339-341 —— 写权限未加载 fail-open，与 users 默认 false 口径不一致。处置 B。
- **F5-P3-006** push/index.vue:159-166 —— 非法校 ID 静默丢弃。建议回显识别到的学校列表。处置 A。

## 6. 覆盖账本摘要
40/40 文件完整读，行数合计 15,587（PowerShell 复算与清单一致）。异常项：无部分读/未读。明细见 `F5-admin-sys-3-ledger.csv`。

## 7. 旧结论复核
本切片为 wave1 首次逐行审，未逐条对照 audit-findings 旧报告；但 capability.ts 内大量「旧结论已被实现推翻」的自校正（RESET_CREDENTIAL 已实现、feedback reply 已落库、activity cover 已补列——见 RETIRED_KEYS capability:216-220）说明该文件已随代码演进，本轮读码与之一致。

## 8. 死代码与半成品清单
本切片 40 文件**均有真实入口**（页面挂路由、shared 被页面引用、composables 被编辑器引用），**未发现无入口的死代码**。App.vue 注释提到「原 setupNetworkMonitor 为零调用死代码，现接线到根组件」（App.vue:16）——已被接线，非死代码。

## 9. 本次审不出结论的问题（需后端/真机）
1. **角色 CRUD / 指派角色是否强制 MFA/第二因子**（roles:508-537, users:282-304 前端无 OTP 字段）：前端不代表服务端不拦，需后端切片核对 `AdminRoleController` 是否走 `AdminMfaService.requireSecondFactor`。
2. **401/403/403 跳登录与 token refresh**：在 `apps/admin/src/api/client.ts` 与 `src/router` 守卫，切片外，未审。
3. **动态菜单与角色映射**：`RouteMeta.roles` 声明在 vite-env.d.ts:22-30，但菜单过滤实现不在本切片。
4. **push 真实到达率/重复推送**：dry-run 与真实发送是否同键去重（capability:162 已登记 announcements 不按 Idempotency-Key 去重，push 是否同病需后端确认）。

## 10. 自检（抽 3 条 finding 回读）
- F5-P2-002：回读 useExportJob.ts:79-81 `if ([...terminal].includes(refreshed.state) || polls >= MAX_POLLS) onTerminal(refreshed)` —— 成立，MAX_POLLS 分支不看状态。
- F5-P2-001：回读 push/index.vue 全文 import（131-141 行）无 `usePermissions`，onSend 无权限判断 —— 成立。
- F5-P3-006：回读 push/index.vue:159-166 `parseSchoolIds` —— 成立，非法值被 filter 静默去掉。
- ledger 行数合计 15,587 = 清单合计（PowerShell 复算）；40 文件逐一登记，无「读目录当读文件」。
