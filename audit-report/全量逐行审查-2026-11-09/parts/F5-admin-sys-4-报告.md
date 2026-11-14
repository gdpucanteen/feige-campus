# F5-admin-sys-4 admin v2 外壳/路由/菜单/全局工具 逐行审查报告（L1）
> 审查范围：`apps/admin/src/layout|router|stores|styles|utils|test`，20 文件 / 4,456 行；时间 2026-11-09；基准 HEAD cc65c494c + 工作树改动
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要
- 覆盖：清单 20 文件，完整读 20，部分读 0，未读 0
- 发现：P0 0 / P1 0 / P2 1 / P3 7；A 5 / B 1 / C 2
- 一句话判断：admin 后台外壳（会话门、RBAC 菜单过滤、切校、登出、主题）结构闭合、守卫与权限复判逻辑有真实测试钉住；可支撑上线，但存在 1 处菜单图标错配（9 个入口图标全错）与一批"写了没人用"的防御工具死代码；权限页（roles/security policy/access-policy）页面本体不在本切片，提权与双人复核未能在本轮判读。

## 2. 最致命的 3 条（带 file:line）
1. **[F5-P2-001] apps/admin/src/layout/menu.ts:51,56,90,137,139,151,210,212,214,216** —— 菜单配置里 `Picture/Document/ScaleToOriginal/Operation/Brush/ChatLineRound/Switch/Bell/Promotion` 这 9 个图标名不在 `layout/index.vue:281-287` 的 `ICON_MAP` 里，`iconOf` 静默回退成 `Odometer`（layout/index.vue:290）。媒体审核台/敏感词库/仲裁队列/底部导航/原生页皮肤/反馈工单/功能开关/协议政策/消息推送配置/消息推送 共 10 个侧边栏入口全部长一个齿轮样图标，测试因 mock 全图标而绿。
2. **[F5-P3-002] apps/admin/src/utils/frontend-helpers.ts:79-224** —— `useSubmitting`/`useDebounce`/`validatePhone`/`validateEmail`/`validateImageFile`/`validateVideoFile`/`sanitizeForm`/`escapeHtml`/`safeCall`/`confirmDelete` 共 10 个"修复 C2/H7/H13/H14/H15/M1~M6"的防御函数，全仓 grep 无任何生产调用方（仅自身 spec 引用）。弱网/防连点/删除二次确认这套护栏实际上没接入任何页面，各页是否自带需逐页切片复核。
3. **[F5-P3-005] apps/admin/src/layout/index.vue:360-362** —— 校区列表接口失败（含一次瞬时 5xx）即把 `schoolSwitcherAvailable` 置 false 永久收起切校器，直到整页刷新；非平台管理员（403）与"接口挂了"两种被混进同一条降级路径。

## 3. 逻辑正确性判读（按 3.1 逐项）
- **状态机/并发**：外壳层无业务状态机。`switchingSchool` 有重入守卫（layout/index.vue:370）；登出 finally 必清令牌+权限缓存（:419-425），正确。
- **租户越权**：当前租户只从 `me()` 读（:434），切校走 `switchSchool` 重签后 `window.location.reload()`，请求不带 schoolId（注释 :93-95）——符合"租户上下文只来自令牌"。切校命令来自服务端返回的校区列表，不是用户手输。
- **权限**：菜单按 `hasPermission(leaf.permission)` 过滤（layout/index.vue:245-251）；守卫二次复判直连 URL（router/index.ts:448-470），含"概况自身无权"改落第一个有权叶子、防自指向死循环（:454-469），且有 MODERATOR 场景测试钉死（router/index.spec.ts:198-230）。fail-open（藏不起菜单不挡人，服务端拦截器裁决）口径一致。**提权与双人复核未覆盖**：/v2/roles、/v2/security/policy、/v2/access-policy 三个权限页本体不在本切片，菜单闸门已配（roles.read / security.policy|ip-whitelist / access.policy），页面内"能否改自己的权限、IP 白名单写入是否双人复核"未审。
- **失败态降级**：审批角标失败静默（:257-264）、me() 失败不拦路（:436-440）、权限加载失败放行（router/index.ts:471-473）——均显式注释口径，非伪装成功。
- **配置保存乐观锁+即时生效**：本切片无配置页本体；仅路由注释声称 settings/switches"热生效"（router/index.ts:382）、page-skin"保存即生效"（:287）。**未能确认**：是否带版本号/乐观锁，需配置页切片验。
- **可观测性**：角标 60s 轮询、定时器 onUnmounted 清理（:449-454）正确。
- **测试质量**：layout/router/stores/utils 的 spec 均真断言；routes-smoke.spec.ts 静态解析路由表+逐视图真实挂载，menu.spec.ts 钉"菜单路径↔路由↔无孤儿"三条一致性，质量高。

## 4. 功能完备性缺口
1. 菜单图标错配（F5-P2-001）——上线前必须修，约 0.2 人日。
2. 防御工具零调用（F5-P3-002）——不必上线前补，但逐页切片要重点核"各页有没有自己的防抖/二次确认"；若大量页面裸写提交，升级为 P1。
3. 权限页双人复核（roles/security policy/access-policy 页面本体）——上线前必须由对应切片出结论，本切片无法替答。

## 5. findings 明细
见 `F5-admin-sys-4-findings.csv`（8 条，file:line 齐全）。

## 6. 覆盖账本摘要
20/20 文件完整读，无部分读、无未读。明细见 `F5-admin-sys-4-ledger.csv`。

## 7. 旧结论复核
- 注释自称"BUG-6 修复：卸载 Layout 不销毁主题监听"（layout/index.vue:441-444）——回代码成立：onUnmounted 只清定时器（:449-454），未调 destroyTheme；layout-interactions.spec.ts:192-197 有回归测试。旧结论成立。
- App.vue:16 注释"setupNetworkMonitor 原为零调用死代码，现接线到根组件"——grep 确认 App.vue:73 已调用。旧结论已被推翻（死代码已消除），成立。

## 8. 死代码与半成品清单
| 文件/符号 | 行数 | 引用证据 | 判定 |
|---|---|---|---|
| `stores/app.ts` unreadCount/setUnreadCount | 16,101-103 | grep 仅自身+app.spec.ts；notifications 页用局部 ref（views/notifications/index.vue:127） | V1 铃铛残留死状态，可删 |
| `stores/app.ts` destroyTheme | 69-75 | grep 无生产调用；layout/index.vue:441 注释明确不调 | 导出悬空，可删 |
| `utils/frontend-helpers.ts` 10 个防御函数 | 79-224 | grep 仅自身 spec | 写了未接入的护栏（见 F5-P3-002） |
| `v2/views/operation/ad-slots.vue` + spec | 全文件 | 路由注释 router/index.ts:121-127、菜单注释 menu.ts:59；无 import 方 | 故意隐藏的半成品（P2-01），视图+API 客户端（v2/api/admin.ts:1924-1938）仍残留，恢复时复用，删除风险=恢复广告位需重写 |

## 9. 本次审不出结论的问题
1. 路由守卫每次导航 `await reloadPermissions()`（router/index.ts:446）是否有缓存/去重——`v2/shared/permissions` 不在本切片，未能确认是否每次导航多发一个请求。
2. 权限页（roles/security policy/access-policy）页面内提权、双人复核、乐观锁——页面本体不在本切片。
3. 各业务配置页"保存即生效"的实现方式（热生效 vs 整页刷新 vs 版本冲突提示）——配置页不在本切片。

## 10. 自检
- 抽 3 条 finding 回读：① F5-P2-001 → 重读 layout/index.vue:281-291，确认 ICON_MAP 字面量无 Picture/Document/Switch 等键，成立；② F5-P3-001 → 重读 stores/app.ts:16,101-103 并 grep 确认无生产方，成立；③ F5-P3-005 → 重读 layout/index.vue:360-362，catch 块只置 false，成立。
- ledger 20 行 vs inventory 20 行，PowerShell 比对一致。
- 无"读目录当读文件"：20 个文件全部 Read 到末行。
