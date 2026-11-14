# W3-F P0 复核：forum_setting 切校开关跨租户写

> 复核对象：`W2-T-P0-001`（来自 `parts\W2-T-配置生效链.md`）
> 复核人：W3-F 独立复核代理（未参与 W2-T 结论产生）
> 时间：2026-11-09；基准 HEAD cc65c494c + 工作树改动；只读，未改 git。
> P0 口径假设：三条业务线（二手 / 跑腿 / 论坛社区）全量上线。

## 0. 判定结论

**旧结论成立（真 P0），但必须附加"1/3/10 校"分档影响说明——原报告把多校部署当作既成事实，没有给出单校/少校阶段的降级口径。**

- 技术事实层面：`forum_setting` 确实是 GLOBAL 单行、无 tenant_id；SCHOOL_ADMIN 确实持有 `forum.settings` 权限键；写路径确实无任何平台级/租户级 scope 校验。
- 但这不是"越权"意义上的破窗（拦截器按 `forum.settings` 键放行，SCHOOL_ADMIN 是**被显式授予**该键的），而是 **数据隔离设计缺口 + 权限目录不一致**：表按 GLOBAL 设计，但权限键按 per-tenant 口径放给了校级管理员，与同目录里 `security.policy` / `settings.payment.manage` 等 4 枚显式 GLOBAL 键的处理标准不一致。
- 危害放大器：该 GLOBAL 表里**包含 `money.withdrawalEnabled`**（资金流开关）和 `identity.loginEnabled` / `content.postingEnabled`（停服开关），不是纯 UX 配置。

## 1. 证据链（独立回代码确认，非引用旧报告）

### 1.1 表结构：GLOBAL 单行，无 tenant_id

`server-v2/feige-bootstrap/src/main/resources/db/migration/V52__forum_settings.sql:8-16`：

```sql
CREATE TABLE forum_setting (
    id            BIGINT       NOT NULL,
    settings_json JSON         NOT NULL,
    version       BIGINT       NOT NULL,
    reason        VARCHAR(200) NULL,
    updated_by    VARCHAR(64)  NULL,
    updated_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id)
) ENGINE = InnoDB COMMENT 'GLOBAL 论坛运行设置（单行，settings_json 覆盖注册表默认）';
```

`V52__forum_settings.sql:18-23` 把自己登记进 schema_catalog：

```sql
('forum_setting', 'GLOBAL', NULL, NULL, 0, NULL,
 NULL, '平台级单行设置，无学校归属', 'platform', 'V52__forum_settings.sql');
```

`tenant_column = NULL`、`tenant_nullable_reason = '平台级单行设置，无学校归属'`——表级元数据明确标注 GLOBAL。迁移注释 line 6-7 还自陈："v1 是全局单行（GLOBAL）：所有租户共享一份阈值；租户层叠（租户覆盖平台默认）等解析链二期"。

### 1.2 仓库读写谓词：无 tenant 维度、无 per-school 覆盖层

`server-v2/feige-infrastructure/src/main/java/com/feige/v2/infrastructure/db/platform/JooqForumSettingRepository.java`：

- line 34：`private static final long SINGLETON_ID = 1L;`
- line 45-49（load 谓词）：`... .where(ID.eq(SINGLETON_ID)) .limit(1) .fetchOne();`
- line 66-74（casUpdate 谓词）：`dsl.update(...) .where(ID.eq(SINGLETON_ID)) .and(VERSION.eq(expectedVersion)) .execute();`
- line 85-92（首次 insert）：`.set(ID, SINGLETON_ID) ...`

全文件没有 `tenant_id` / `school_id` 字段、谓词或参数。`ForumSettingStore` 接口（`com.feige.v2.platform.operation.ForumSettingStore`）方法签名只有 `load()` 与 `casUpdate(values, expectedVersion, reason, updatedBy, at)`——**接口层就没有 tenant 入参位置**。

`ForumSettingsService.java:42-70` 的 `current()` 与 line 73-91 的 `update()` 全程不接收 `ActiveTenant`，合并逻辑是 `current().values()` + `overrides`，无租户层叠。**不存在 per-school 覆盖表/覆盖层**（grep 整个 server-v2 未见 `forum_setting_override` / `forum_setting_school` 类对象）。

### 1.3 权限：SCHOOL_ADMIN 确实持有 `forum.settings`

`server-v2/feige-identity/src/main/java/com/feige/v2/identity/application/AdminPermissionCatalog.java`：

- line 83-89（GROUP_FORUM）：`new Option("forum.settings", "论坛设置中心")`
- line 195-201（SCHOOL_ADMIN_KEYS）：

```java
private static final Set<String> SCHOOL_ADMIN_KEYS = INDEX.keySet().stream()
        .filter(key -> !Set.of("security.policy", "security.ip-whitelist",
                "settings.payment.manage",
                "miniapp.agreements.publish").contains(key))
        .collect(Collectors.toUnmodifiableSet());
```

`SCHOOL_ADMIN_KEYS = 全部键 − 显式列出的 4 枚`。`forum.settings` **不在排除集**，即 SCHOOL_ADMIN 内置角色被显式授予 `forum.settings`。

### 1.4 拦截器：路径确实映射到该键

`server-v2/feige-web/src/main/java/com/feige/v2/web/security/AdminPermissionInterceptor.java:89`：

```java
new Rule(null, "/api/v2/admin/forum/**", "forum.settings"),
```

`PUT /api/v2/admin/forum/settings` 命中这条规则，需要 `forum.settings` 键。SCHOOL_ADMIN 持有该键 → 拦截器放行。

### 1.5 控制器：粗闸 + 无平台级校验

`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminForumSettingsController.java:53-62`：

```java
@PutMapping("/forum/settings")
public ForumSettingsView update(@RequestBody @Valid ForumSettingsUpdateRequest body,
                                HttpServletRequest request) {
    var admin = V2AdminRequests.administrator(request);
    long version = settings.update(new java.util.HashMap<>(body.overrides()), body.expectedVersion(),
            body.reason(), admin.actorId().value());
    ...
}
```

`V2AdminRequests.administrator(request)`（`V2AdminRequests.java:28-34`）只判"是否管理角色族"（`administrative()`），不判 `isPlatformAdmin()`、不校验 `ActiveTenant` 是否跨校。`ForumSettingsService.update()` 内部也没有再次校验 actor 角色——只校验 reason 长度与 CAS version。

### 1.6 危害放大器：`money.withdrawalEnabled` 真实关闸

- `ForumSettingRegistry.java:97`：`public static final String MONEY_WITHDRAWAL_ENABLED = "money.withdrawalEnabled";`
- `V2MoneyConfiguration.java:565`：注释"提现总开关（money.withdrawalEnabled，fail-closed）：热读 forum_setting，0=关闭提现"
- `WalletApplicationService.java:203-205`：`if (!withdrawalEnabled.getAsBoolean()) { ... 拒绝提现 ... }`

即：A 校管理员 PUT 一次 `money.withdrawalEnabled=0`，B/C/D 校下一次提现请求立即被拒。

## 2. 三档实际影响

| 部署规模 | 跨租户影响 | 利用门槛 | 判定档位 |
|---|---|---|---|
| **1 校** | 无。全平台只有自己，A 校管理员关自己的提现，本就属于其职权范围。 | 无 | **P3 / 非问题**（同表同键，无第二方受损） |
| **3 校** | A 校管理员改 `money.withdrawalEnabled=0` → B、C 校提现同时被拒；改 `identity.loginEnabled=0` → 三校全体学生登录被拒。 | 1 个可信校级管理员误操作或恶意；需持有 `forum.settings` 键（内置角色默认持有）。无外部攻击面。 | **P1**（多校部署的内部操作风险，非外部攻击） |
| **10 校及以上** | 1 个校级管理员的误点 / 被社工 / 恶意离职，可同时停 9 所学校的提现、登录、发帖、二手发布、跑腿接单。无审计历史、无回滚、无第二人复核。 | 同上，但 blast radius = N-1。 | **P0**（多租户 SaaS 数据隔离失败 + 资金流开关被跨租户写） |

**当前阶段（仓库未声明首校数，按"三条业务线全量上线"最严口径）= P0。**
拿到"首年只上 1 校 / 3 校"确认后，由编排方统一下调到 P1（3 校）或 P3（1 校）。

## 3. 为什么不是误报、也不是 P2

- **不是误报**：表无 tenant_id（V52:18-23 自陈）、SCHOOL_ADMIN 持有键（Catalog:195-201）、写路径无平台校验（Controller:56 + Service:73-91）、开关真关闸（WalletApplicationService:205）。四环全部独立回代码确认。
- **不是 P2**：W2-T 把同构的 `miniapp.nav` / `miniapp.notifications` / `contact.manage` 定为 P2-001，理由是这些是品牌/客服 UX 面。`forum.settings` 的关键差异是它**包含资金流开关（money.withdrawalEnabled）和停服开关（loginEnabled/postingEnabled）**，blast radius 从"换底栏样式"升级到"全平台停提现/停登录"。
- **不是"已被设计接受"**：Catalog 对 `security.policy` / `security.ip-whitelist` / `settings.payment.manage` / `miniapp.agreements.publish` 四枚键都加了显式 GLOBAL 注释并从 SCHOOL_ADMIN_KEYS 排除（line 73-77、170-172、197-200）。`settings.payment.manage` 注释原文"改的是全部学校的收单资金面，校级管理员不持有"——这正是 `money.withdrawalEnabled` 的同构场景，唯独漏了 forum.settings。这是**目录维护不一致**，不是有意授权。

## 4. 最小修复方向（不改代码，只描述）

按工作量从小到大三选一或叠加：

1. **一行修复（A 类，立即止血）**：在 `AdminPermissionCatalog.SCHOOL_ADMIN_KEYS` 的排除 `Set.of(...)` 里追加 `"forum.settings"`，与既有 4 枚 GLOBAL 键同处理。SCHOOL_ADMIN 失去论坛设置中心写权，PLATFORM_ADMIN 保留。代价：校级管理员原本能调的评论分页/缓存 TTL 等运营旋钮被收回，需 PM 确认是否接受。
2. **结构修复（B 类，二期）**：按 V52 注释自己预告的路线，加 `forum_setting_override(tenant_id, key, value, ...)` 表，读路径 = 平台默认 → 平台行 → 校覆盖层叠。校级管理员只能写本校 override，GLOBAL 行仍只平台管理员可写。工作量：迁移 + 仓库双读 + Service 层叠 + 契约加校维度 + 后台表单分校视图。
3. **纵深补强（A/B 叠加）**：对 `money.withdrawalEnabled` / `identity.loginEnabled` / `content.postingEnabled` 等停服/资金键，写路径强制走 `operation_audit` 登记 SensitiveAction + 双人复核（复用 `money.dualApprovalThresholdMinor` 已有审批通道）；并补 `forum_setting_history` 表解决"误关后查不回上一次值"（对应 W2-T-P1-001）。

**推荐组合**：上线前先做 1（一行，立刻把 blast radius 从跨校压到"只有平台管理员能动"），把 2 排进二期路线图，3 与 W2-T-P1-001 合并实施。

## 5. 与旧结论的差异

| 维度 | 旧结论 W2-T-P0-001 | 本复核 |
|---|---|---|
| 技术事实 | 成立 | **独立复现，成立** |
| 严重度 | P0 | **维持 P0（最严口径下）**，但明确 1 校=P3 / 3 校=P1 的降级条件 |
| 定性 | "跨校越权改全局开关" | 修正为"**权限目录与数据隔离设计不一致**"——SCHOOL_ADMIN 是被显式授予键的，不是破窗；问题在 GLOBAL 表不该给 per-tenant 写权 |
| 修复建议 | 排除 `forum.settings` / `miniapp.nav` / `miniapp.notifications` / `contact.manage` | 同上 + 明确排序：先收 `forum.settings`（资金面），其余三枚 UX 面可缓 |
| 未覆盖点 | 未给三档影响 | 本报告 §2 补齐 |

## 6. 自检

- 抽 3 行回读：
  1. `JooqForumSettingRepository.java:34` SINGLETON_ID=1L —— 已读全文 1-137，确认。
  2. `AdminPermissionCatalog.java:195-201` SCHOOL_ADMIN_KEYS filter 集 —— 已读全文 1-246，确认仅排除 4 键。
  3. `V2AdminForumSettingsController.java:56` `administrator(request)` —— 已读全文 1-75，确认未做平台级校验。
- 未修改任何业务代码、配置、迁移、git 状态。
