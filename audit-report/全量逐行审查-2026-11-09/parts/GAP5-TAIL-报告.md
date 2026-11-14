# GAP5-TAIL 管理端运营写路径尾段 + 低代码发布同步文档 逐行审查报告（L1）

> 审查范围：3 个文件（V2AdminOperationController.java / 其 Test / V2-LOWCODE-PUBLISH-SYNC.md）；时间 2026-11-09；基准工作树现状（只读，未跑 git）
> **P0 口径假设：三条业务线（二手/跑腿/论坛社区）全量上线**（用户尚未确认上线范围，按最严口径）

## 1. 结论摘要

- **覆盖：3 文件共 2482 行，实读 2482 行，缺口 0。**（磁盘实测：Controller 1030、Test 1345、MD 107；Python `len(read().splitlines())` 口径）
- 覆盖状态：3 文件全部「完整读」到磁盘末行；部分读 0，未读 0。
- 发现：P0 0 / P1 0 / P2 1 / P3 2；A 3 / B 0 / C 0。
- 一句话判断：本批增量**不是新的"运营操作控制台"写端点**——Controller 尾部新增段（约 985-1030 行）全是 `private` 视图映射与状态翻译助手（FeedbackTicket.repliedAt 透传、导出 state fail-fast、Board/Activity 视图组装），没有新的 `@*Mapping`，因此不引入新的越权面；既有端点的粗/细闸与租户谓词经读码 + 测试双重成立。低代码发布同步运维文档所写命令/端点/权限键均真实存在。

## 2. 最致命的 3 条

本批无 P0/P1。次严重 3 条：

1. **[GAP5-P2-001]** `V2AdminOperationController.java:603-614` `GET /admin/exports` 列表端点的 `limit` 参数无上下界校验（对比同文件 `listAdminMedia` 425-427 行有 1~100 校验），管理端可传超大 limit 拉全表。
2. **[GAP5-P3-002]** `V2AdminOperationController.java:657` 注释称"九个契约取值全部有读规格"并只枚举 5+4=9，但 `ExportResource` 枚举（663-674）实际 11 个值；`WITHDRAWALS`/`OPERATIONAL_REPORTS`（673-674）是契约真值（openapi.yaml:19627）却未入注释枚举，也无单测断言其 subject 翻译。
3. **[GAP5-P3-003]** `V2-LOWCODE-PUBLISH-SYNC.md:94` 写"`PAGE_ROUTES` 登记"，代码真实符号是 `LOWCODE_PAGE_ROUTES`（`packages/api-contract/src/lowcode/route-registry`，`page-editor-v3/index.vue:1284` import）。文档概念正确、符号名不准。

## 3. 逻辑正确性判读（按 3.1 逐项）

- **业务逻辑/状态机**：新增段（985-1030）不触碰状态机，纯 DTO 组装。`mapState`（998-1010）把导出内部态 `PENDING/RUNNING/DONE/FAILED/EXPIRED` 翻成契约词 `QUEUED/RUNNING/SUCCEEDED/FAILED/EXPIRED`，并对未知态 `default -> throw INTERNAL_ERROR`（1007-1009），不再把库里新词透到线上——这是正确的 fail-fast（注释 1005-1006 自陈修正了旧的 `default -> state` 漏放）。
- **并发/幂等/事务**：新增段不涉及。既有写路径幂等键预留/完成/abandon（914-952）与 UnitOfWork 事务边界未在本批改动。
- **金额账务**：`toView(Activity)`（1019-1029）取 `activity.fee().minor()/currency()`，未绕过 `Money` 值对象；不裸传 BigDecimal。
- **租户与越权（重点核对）**：Controller 每个端点第一行都取 `ActiveTenant admin = V2AdminRequests.administrator(request)`（公告/页面/反馈/板块/活动，127/161/173/191/222/302/338/375/386/406/424/453/469/518/535/701/714/750/764/777/793/834），导出队列收窄为 `moneyOperator(request)`（559/588/606）。`V2AdminRequests`（28-48）粗闸 = 未登录 401、非管理角色 403，并对 `AdminPermissionInterceptor.ATTR_CUSTOM_ROLE` 持标请求让路（细闸按路径→权限键裁决，见 AdminPermissionInterceptor:131 `miniapp.editor`）。租户谓词只来自服务端签发的 `ActiveTenant`，随每次服务调用下传；请求体/路径不含可信任的 schoolId。跨校由服务层 `requireSameTenant` 抛 403 TENANT_MISMATCH（测试 824-834 复现）。
- **失败态与降级**：新增段无外部 IO。`requireId`（890-895）对非法 UUIDv7 响亮 400，不进领域。
- **契约一致性**：导出 resource 枚举与 openapi.yaml:19627 一致（11 值含 WITHDRAWALS/OPERATIONAL_REPORTS）；`/api/v2/admin/exports` 集合 GET 在契约 11530 有定义。
- **可观测性**：敏感动作（页面发布/下线/回滚、活动取消/结算、媒体审核预览）落 `operation_audit` 或 `auditTrail.allow/deny`，未在本批改动。
- **测试质量**：尾部新增 71 行是测试替身（`InMemoryIdempotencyLog` 1216-1255、`FakeBoardRepository` 1256-1290、`FakeActivityRepository` 1293-1344），不是弱断言；业务用例（如 createsExportJob 403-410、cancelActivity 723-732、settleActivity 750-762）均 `jsonPath` 具体值 + `verify` 交互次数 + `ArgumentCaptor` 断言 tenantId，真断言成立。无 `@Disabled`。

## 4. 功能完备性缺口

- 本批增量不构成新业务能力，无"能不能上线做生意"的缺口。
- 低代码发布同步文档（MD）所述两条通道（schema 直查库/runtime GET、皮肤/导航 10s TTL）经核对：`GET /api/v2/lowcode/pages/{pageKey}/runtime` 存在（`V2LowcodeRuntimeController.java:35`，scope 仅来自 `V2Requests.tenant`，无缓存注解，与文档"直查库无缓存"一致）；`GET /api/v2/page-skins` 存在（`V2PageSkinClientController.java:27`），管理端 `GET/PUT /api/v2/admin/page-skins` 存在；`miniapp.editor` 权限键存在；证据文件 `audit-evidence/lowcode-effective-20261008/RESULTS.md` 真实存在。文档可用于 staging 验收。

## 5. findings 明细（与 findings.csv 对应）

- **GAP5-P2-001（A）** `V2AdminOperationController.java:603-614`：`listExports` 的 `limit` 无 `1..N` 校验。证据：`@RequestParam(defaultValue = "20") int limit` 后直接 `adminQueries.listRecentExports(operator, limit)`，无 425-427 行那样的 `if (limit < 1 || limit > 100)`。影响：管理员可传超大/负数 limit 放大读模型扫描面（虽为本校小表、且 moneyOperator 粗闸已挡掉普通学生）。建议：补 `if (limit < 1 || limit > 100) throw VALIDATION_FAILED`。处置 A。
- **GAP5-P3-002（A）** `V2AdminOperationController.java:657,673-674`：注释"九个契约取值"与枚举实际 11 值不符，`WITHDRAWALS→withdrawal`、`OPERATIONAL_REPORTS→operational_report` 未入注释、无单测覆盖其翻译（测试 456-476 只验 PAYMENTS/LEDGER/VERIFICATIONS/AUDIT_LOGS 四个）。影响：文档性误导，非运行时错误。建议：注释补全 11 值或改"契约全集"；测试循环补这两个 resource。处置 A。
- **GAP5-P3-003（A）** `docs/operations/V2-LOWCODE-PUBLISH-SYNC.md:94`：`PAGE_ROUTES` 应为 `LOWCODE_PAGE_ROUTES`。影响：运维按图索骥 grep 时找不到符号。建议：改名对齐代码。处置 A。

## 6. 覆盖账本摘要

3 行全部 `完整读` 到磁盘末行，无异常。详见 GAP5-TAIL-ledger.csv。

## 7. 旧结论复核

本批为尾段补读，未发现旧报告对这 3 文件标"已修复/已接受"而被代码推翻的条目。mapState 的 fail-fast 修正（旧 `default -> state` 漏放）经代码核实成立。

## 8. 死代码与半成品清单

无。尾部 `private` 助手均被同文件 `toView/mapState` 链路调用；MD 文档无悬空命令。

## 9. 本次审不出结论的问题

- `listRecentExports` 读模型对超大 limit 是否真有上限（仓储层 SQL 是否 `LIMIT ?`）未追到实现，仅在交付层发现无校验——归 C，需真库/真读模型确认影响半径。
- 皮肤/导航的"服务端 10s TTL"具体实现未在本批展开核对（本批范围是 Controller + Test + 该 MD 本身）；MD 自述与 `V2PlatformConfiguration.java:338` 注释一致，TTL 真值归 L3 运行时验证。

## 10. 自检

- 抽 3 条 finding 回读：①listExports 无 limit 校验 → 复读 603-614 行确认无 `if` 边界，成立；②枚举 11 值 vs 注释 9 → 复读 663-674 与 openapi.yaml:19627 确认 11 值，成立；③MD PAGE_ROUTES → grep 确认真实符号 LOWCODE_PAGE_ROUTES，成立。
- ledger 3 行与本批 3 文件一一对应，read_to_line = Python splitlines 实测末行（1030/1345/107）。
- 无"读目录当读文件"：三个文件均打开逐行读完。
