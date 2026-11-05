# PMX-P2-10 证据：通知未读数按类目 + 胶囊角标

- 日期：2026-11-06
- 基线：`8187998c`（main；提交前 HEAD）

## 改动

- 契约新增 `GET /api/v2/notifications/unread-counts` 与 `NotificationUnreadCounts`：
  `counts` 恒含九个类目（COMMENT/REPLY/REACTION/FOLLOW/DM/SYSTEM/TRADE/VERIFICATION/REMINDER，
  无未读为 0），`total` 为九类之和；`total` 进 `TOTAL_COUNT_SCHEMA_EXEMPTIONS`
  （全局计数、无游标，不是分页总条数）。
- 社交源：`IdempotentNotificationRepository.unreadCountsByAction`（jOOQ 一次 GROUP BY action，
  仅社交行动行 + 未读 + 同租户），`NotificationApplicationService.unreadCountsByCategory`
  按与 `actionsOfCategory` 互逆的 `categoryOfAction` 归档；六个社交类目恒在。
- 平台源：`NotificationFactGateway.unreadInboxCountsByKind`（jOOQ 一次 GROUP BY kind，
  INBOX_ROW + 未读 + 同租户），`PlatformNotificationInboxService.unreadCounts` 用与列表同一
  `categoryOf` 派生四类目；控制器把两源同名类目相加（SYSTEM 两源各计各的），`total` 求和。
- 小程序：`content.ts` 增 `getNotificationUnreadCounts`；`NotificationsPanel` 的类目胶囊渲染
  未读角标（>99 显示 `99+`），点开一条后该类目与总数各减一，全部已读后回源真值；
  聚合请求失败只牺牲角标，列表与工具栏退回原有口径（不伪造 0）。
- 附带补齐：HEAD 的 `V2NotificationControllerTest`（`6d647e86` 落链）已断言
  `outcome/decisionReason` 三格，但 HEAD 控制器未发射（该提交只带测试未带实现）；
  本卡提交的控制器文件包含该交付层接线，HEAD 这条红随之转绿。

## 读数（2026-11-06 现跑）

- 后端定向：`NotificationApplicationServiceTest` **10/10**、
  `PlatformNotificationInboxServiceTest` **4/4**、`V2NotificationControllerTest` **18/18**。
- 后端完整模块：feige-social **177/177**、feige-platform **411/411**、feige-web **1080/1080**，
  failures/errors/skipped 均为 0。
- 前端：`NotificationsPanel.spec.ts` **7/7**；`pnpm -C apps/mini-program type-check` 通过。
- 契约：`pnpm -C packages/api-contract test` **202/202**（含操作数 461 → 462）。
- `check-contract-sync.mjs`：本卡路由已消费；仅剩 V-20 既有 3 项缺口（非本卡）。
- `check-committed-tree-imports.mjs --ref HEAD`：exit=1，缺失 21 处（Java 16／前端 5）；
  与父提交 `8187998c` 读数完全一致（该闸在父提交即红），全部是 V-20 同意/隐私授权未入链的定义，
  本卡未改变扫描面。进一步干净树复核：定义侧共 8 个源文件未跟踪（闸外还有同包 `ConsentRules`），
  另有 2 处接线已修改未提交；clean HEAD `mvn -pl feige-identity -am compile` 首批 11 错。
  逐项清单见台账 §四。
- **同日后续（不在 P2-10 提交内）**：8 个定义 + 3 个测试由 `85c9c002`、2 处接线由 `b4f4c59f` 补链；
  自足性闸复跑 **缺失 0（Java 0／前端 0）**；干净 HEAD identity 全量单测 **232/232**；
  全 reactor `test-compile` 仍卡在 money 的存量替身（`PaymentCallbackWiringTest` 未实现
  `V2Metrics.mediaMachineReview`，该替身早于抽象方法提交，并非 V-20 缺口）。见台账 §四。

## 未验证

- 真机/weapp 产物回看未跑：角标为样式层新增（`v2-notify__chip-badge`），逻辑由 vitest 与
  vue-tsc 覆盖，视觉对比度需真机构建后回看。
- 全 reactor `mvn test` 未复跑：并行会话未提交的 `StudentContentVisibilityTest` 引用了不存在的
  `ReaderCase.VERIFIED`，`feige-content` 测试编译先红。本卡以
  `-Dmaven.test.skip=true install` 安装主件后按模块跑完整单测（上述三个模块）。

## 回滚

契约与端点均为新增；小程序对聚合端点失败有降级路径（列表与旧口径总数照常），
回滚后端时无需同批回滚前端。
