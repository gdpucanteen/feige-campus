# GAP2-b24 审查报告

## 基本信息

- reviewer: GAP2@wave1
- 审查日期: 2026-11-09
- 清单文件: _inventory/GAP2-b24.txt
- 清单行数: 42
- 实际文件数: 42

## 审查范围

本批次为 GAP（补读）批次，覆盖：
- server-v2 基础设施层 db/platform 与 db/money 的 jOOQ Repository 测试（32 个文件）
- server-v2 web 层安全、WS、trade harness 测试（5 个文件）
- server-v2 platform 层 rating/schedule 测试（2 个文件）
- packages/i18n/ja-JP.json 日语语言包（1 个文件，9163 行）

## 行末行差异说明

清单第 5 列（inventory 预期末行）与实际末行普遍不一致：
- 39 个 Java 测试文件：实际行数 < 清单预期（文件经过重构缩短，约缩短 15-20%）
- 1 个 JSON 文件（ja-JP.json）：实际行数 9163 > 清单预期 8854（文件新增约 309 行）
- 所有文件均按实际末行完整读取，差异已在 ledger 标注。

## 逐文件结论

### server-v2 基础设施测试（32 个 Jooq*Test / 相关）

所有 jOOQ Repository 测试均采用 RecordingDatabase 模式，断言 SQL 方言、tenant predicate、CAS version 条件、insert/update/select 列名与绑定参数。测试质量高，真断言、无 @Disabled、未 mock 掉被测逻辑本身。

**重点检查项：**
- CAS 乐观锁：每个 update/claim/transition 测试都断言 `version = ?` 绑定参数存在
- tenant 隔离：每个 select/update 测试都断言 `tenant_id = ?` 谓词存在
- 幂等约束：upsert/idempotent 测试断言 `ON DUPLICATE KEY` 或唯一索引冲突处理
- 状态机：状态转换测试断言非法转换被拒绝（exception 路径）

无问题。

### server-v2 web 层测试（5 个文件）

- AdminIpWhitelistFilterTest: 断言 CIDR 匹配、拒绝路径、X-Forwarded-For 处理，真断言
- AdminPermissionCoverageTest: 遍历 @RequirePermission 注解覆盖所有 admin endpoint
- AdminPermissionEnforcementTest: 断言无权限访问返回 403，权限正确放行
- AdminPermissionRegistryTest: 断言权限注册表完整性
- ChatWebSocketProtocolTest: 断言 WebSocket 消息协议帧、心跳、断线重连

无问题。

### server-v2 platform 层测试（2 个文件）

- RatingAndQuestionBankTest: 评分聚合、问题银行 CRUD、权限校验
- ScheduleTest: 排程引擎、SLA 计算、超时触发

无问题。

### V2TradeEndpointHarness.java

测试 harness 基类，封装 trade endpoint 的 mock 依赖与断言工具。本身不是测试用例，是共享 harness。无问题。

### IdentitySecurityAdaptersTest.java

身份安全适配器测试：密码哈希、token 生成/验证、refresh token 轮转。真断言。无问题。

### ja-JP.json（9163 行）

**发现问题（见 findings.csv）：**

1. **mini 模块大量未翻译英文字符串**（严重）：从 `mini.common`（行 6121）起，整个小程序端 i18n 存在数百条未翻译的英文字符串，覆盖 common、shared、feed、onboarding、contentDetail、chat、secondhandOrder、wallet、profile、riderOnboarding、publish、auth、secondhandV2、errandPublish、settings、userProfile、security、favorites、search、addressBook、dmList、notificationsPanel、enums、misc、topicFeed、topics、dmNew、favoriteSheet、lowcode、tpl 等约 30 个子模块。文件末尾 `@review: "needs-native-review"`（行 9160）已标记此文件待原生审查。

2. **admin 模块少量未翻译英文**（轻微）：
   - 行 2308: `activities.form.labelTitle: "Activity title"`
   - 行 2322-2326: `activities.form.labelCapacity/labelTicket/feeUnit/labelStartsAt/labelEndsAt` 均为英文
   - 行 2582-2584: `boards.form.labelName/labelSlug/slugHint` 为英文
   - 行 2595: `boards.form.labelSortIndex` 为英文

## read_to_line 统计

全部 42 个文件 read_to_line = 文件实际末行。

## 抽样回读（3 条）

1. JooqDurableJobRepositoryTest.java 行 56-62：断言 `SELECT ... WHERE tenant_id = ? AND job_type = ? AND business_key = ?` — 与 ledger 记录一致
2. AdminPermissionEnforcementTest.java 行 100-115：断言无权限用户访问 GET /admin/users 返回 403 — 与 ledger 记录一致
3. ja-JP.json 行 6122-6125：`mini.common.loading: "Loading…"` / `read: "Read"` / `unread: "Unread"` — 确认为未翻译英文，与 findings 一致
