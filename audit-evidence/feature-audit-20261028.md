# 测试质量审计 + 功能审计报告（删 vs 补决策）

- **扫描日期**：2026-10-28
- **扫描范围**：`server-v2/` 全部 Java 测试（505 文件，含 `*Test.java` / `*IT.java` / `*Tests.java`）+ `apps/mini-program`、`apps/admin`、`packages/*` 全部 `.spec/.test`（229 文件）
- **原则**：本报告只列清单与决策建议，**不实际删除/修改任何文件**。删除项待主流程拍板后由覆盖率 agent 或后续任务执行，避免并发冲突。
- **扫描工具**：`audit-evidence/_scan_tests.py`、`_scan_features2.py`、`_scan_i18n.py`（原始 JSON 落在 `_test-quality-raw.json`、`_feature-audit-raw.json`、`_i18n-unused.json`）

---

## 一、测试质量审计

### 1.1 总体结论

| 维度 | 数量 | 说明 |
|---|---|---|
| 扫描 Java 测试文件 | 505 | 含单元 + MockMvc + ArchUnit + 集成 |
| 扫描前端测试文件 | 229 | Vitest + 契约一致性测试 |
| `@Disabled` / `@Ignore` | **0** | 无被禁用的 Java 测试 |
| `.skip` / `.only` / `xit` / `xdescribe` / `it.todo` | **0** | 前端无跳过/聚焦/占位 |
| 被注释掉的 `@Test` / `it(...)` | **0** | 无注释测试块 |
| `expect(true).toBe(true)` / `assertTrue(true)` 恒真断言 | **0** | 无恒真断言 |
| Mock 掉被测对象本身（测了个寂寞） | 0（启发式未命中） | 见 1.4 局限性 |
| `no_assertion` / `no_expect` 真阳性 | **1** | 见 1.2 |

### 1.2 真阳性问题清单（建议修，不建议删）

| # | 文件:行 | 问题 | 建议 |
|---|---|---|---|
| 1 | `server-v2/feige-commerce/src/test/java/com/feige/v2/commerce/domain/policy/SecondhandImRetentionTest.java:12` | `acceptsOnlyFixedNinetyDayAutomaticDestruction()` 只调用 `new ImRetention(90, true).validate()`，**没有任何显式断言**。靠"不抛异常"反推校验通过，但下一条测试（16–23 行）才真正验证拒绝路径。这是一个"happy-path 静默通过"的弱测试——如果 `validate()` 未来变成空方法，本测试照样绿。 | **修**：改为 `assertThatCode(() -> new ImRetention(90, true).validate()).doesNotThrowAnyException();`（AssertJ）。不要删——它锁定了"90 天 + 自动销毁"这个合法值。 |

### 1.3 误报说明（已人工复核，不是问题）

以下是扫描器初筛命中、人工读码后确认为**真实断言**的条目，列出以证明复核过程：

- `V2ModuleArchitectureTest.java`（50/59/71/86/102/117/132/145 行）—— ArchUnit DSL：`noClasses()...should()...check(productionClasses)`。这是架构守卫断言，失败会抛异常。**保留**。
- `AdminPermissionCoverageTest.java:67` —— 方法体末尾 `assertThat(missing).isEmpty()` / `assertThat(unknownKeys).isEmpty()`（87–89 行），多行断言被正则漏识别。**保留**。
- `LowcodeNode.spec.ts:1183 / 1220` —— 末尾调用 `assertBubbled(wrapper)`（1198/1235 行），该 helper 内部断言事件冒泡。**保留**。
- `routes-smoke.spec.ts:143` —— 147 行 `expect(noTitle, ...).toEqual([])`。**保留**。
- `contract-consistency.spec.ts:59` —— 70 行 `expect(problems, ...).toEqual([])`。**保留**。
- `generated-sync.spec.ts:124 / 132` —— 126–129、136–137 行 `expect(committed).toBe(fresh)` / `expect(mutated).not.toBe(fresh)`。**保留**。

### 1.4 扫描器局限性（未覆盖项）

- **Mock 掉被测对象**：未做"构造函数注入时把 SUT 类也 `@Mock`"的跨文件比对（噪声大、误报多）。如需人工抽检，重点看 `*EndpointTest` 里 `@Mock OrderService` 是否与被测 `OrderServiceTest` 同包。
- **setup 吞错**：未检测 `try { ... } catch (Throwable t) { /* ignore */ }` 模式。
- **过时断言**：未做"修过 bug 但测试没跟上"的 git blame 比对——这需要历史 diff，超出静态扫描范围。
- **覆盖率**：本审计只看"测试质量气味"，不看覆盖率数字（覆盖率由并行 agent 负责）。

---

## 二、功能审计（删 vs 补决策表）

### 2.1 前端

#### 2.1.1 小程序页面（`apps/mini-program/src/v2/pages` + `pages-trade`）

| 检查项 | 数量 | 结论 |
|---|---|---|
| 磁盘上 `index.vue` 页面 | 39（主包 19 + 分包 20） | |
| `app.config.ts` 注册主包 | 19 | 与磁盘完全一致 |
| `subPackages.pages` 注册分包 | 20 | 与磁盘完全一致 |
| **孤儿页面（磁盘有但路由没挂）** | **0** | 无 |
| **注册了但磁盘缺失** | **0** | 无 |

**决策**：无前端页面需要删除。

#### 2.1.2 管理后台视图（`apps/admin/src/v2/views`）

| 检查项 | 数量 | 结论 |
|---|---|---|
| 磁盘 `.vue` 视图 | 60 | |
| `router/index.ts` 动态 import 挂载 | 54 | 与磁盘主视图一一对应 |
| 未挂路由但被兄弟组件引用的子组件 | 6 | `login/PasswordStrengthMeter.vue`、`page-editor-v3/{ColorPicker,FallbackCanvas,FallbackNode,FontControls,SizeInput}.vue` —— 全部经 grep 确认被同目录父视图 import，**是子组件不是孤儿** |
| **孤儿视图（路由没挂、也没人 import）** | **0** | 无 |

**决策**：无后台视图需要删除。

#### 2.1.3 预留 UI 骨架（半完成但有业务价值）

| 文件 | 状态 | 决策 | 理由 |
|---|---|---|---|
| `apps/admin/src/v2/views/riders/earnings.vue` | 路由已挂（`/v2/riders/earnings`），模板完整，等 admin 侧骑手收益端点 | **保留** | router 注释明确"UI 骨架，等端点落地后接线"；2026-10-28 骑手收益功能正在 mini 侧上线，admin 端接线是规划中任务。删除会丢工作进度。 |
| `apps/admin/src/v2/views/settings/feed.vue` | 路由已挂，`el-alert` 已说明"推荐模式已接 forum_setting，下方四项排序权重尚未登记" | **保留** | 部分功能已活（feed.recommendMode），部分权重占位禁用。不是死代码。 |

#### 2.1.4 组件 / 工具函数零引用扫描

对 `apps/*/src/v2/{components,shared,services,stores,utils,lowcode}` 下 49 个非 index、非测试文件做了词级 grep：

- **零引用文件数：0**。所有候选组件/工具至少被 2 个其他文件引用。
- 无重复实现（同名文件在不同目录）。

#### 2.1.5 i18n 键

- `packages/i18n/src/locales/{zh-CN,en-US,ja-JP,zh-TW}/*.json` 共 4 语言 × 11 模块，键数由 `i18n-check.cjs` 做跨语言 parity 校验（已存在且通过）。
- **未做"未引用键"扫描**：实际调用形如 `t('admin.v2.common.confirm')`，运行时带 `admin.v2.` 前缀，静态 flatten JSON 后直接 grep 会产生 482/490 误报。本项**标记为未完成**，需要后续按 i18n 实例的实际前缀前缀匹配重扫，不在本轮结论内。

### 2.2 后端（`server-v2`）

| 检查项 | 数量 | 结论 |
|---|---|---|
| `@RestController` 端点（方法级 `@Get/Post/Put/Delete/PatchMapping`） | 358 | |
| `packages/api-contract/openapi.yaml` 路径 | 321 | |
| **端点在 openapi.yaml 中缺失** | **0** | 所有端点都有契约登记（358 vs 321 的差额是 openapi 里参数化路径合并 + 同路径多方法） |
| `*Service/*Repository/*Gateway/*Client/*Provider/*Policy/*Factory` 生产类 | 全量 | |
| **零生产调用方的服务/仓储类** | **0** | 每个类至少被 2 个其他生产文件引用（测试引用不计） |
| 仅测试引用的生产代码 | 0 | 未发现 |
| `@Scheduled` 定时任务 | 21 | 全部为生产 worker（Outbox/MoneyJob/CommerceSettlement/ImRetentionDestroy 等），**不是死代码** |

**决策**：后端无端点、无服务、无仓储需要删除。

---

## 三、删 vs 补决策汇总

### 3.1 可安全删除（待主流程拍板）

**无。** 本轮扫描未发现"零引用 + 无业务价值"的生产文件。

### 3.2 保留并说明理由

| 项 | 类型 | 保留理由 |
|---|---|---|
| `SecondhandImRetentionTest.java:12` | 弱测试 | 锁合法值；改为 AssertJ `doesNotThrowAnyException()` 即可，不删 |
| `admin/views/riders/earnings.vue` | UI 骨架 | 等 admin 骑手收益端点，规划中 |
| `admin/views/settings/feed.vue` | 半接线视图 | feed.recommendMode 已活，权重占位禁用 |
| `admin/views/page-editor-v3/{ColorPicker,FallbackCanvas,FallbackNode,FontControls,SizeInput}.vue` | 子组件 | 被 page-editor-v3/index.vue import |
| `admin/views/login/PasswordStrengthMeter.vue` | 子组件 | 被 login/index.vue import |
| 21 个 `@Scheduled` worker | 生产定时任务 | Outbox/资金/留存/清理的核心履约链路 |

### 3.3 建议"修"而非"删"的测试

只有 1 条：`SecondhandImRetentionTest.acceptsOnlyFixedNinetyDayAutomaticDestruction` 补显式断言。

### 3.4 重复实现 / 合并建议

**未发现**。代码库经 V2-only 重构（2026-10-04 V1 路由/双写/影子流量整体删除），架构测试 `V2ModuleArchitectureTest` 持续守卫"跨上下文不直连"、"领域不依赖适配器"，重复实现空间被门禁压得很死。

---

## 四、未覆盖项与局限性（诚实声明）

1. **i18n 未引用键**：静态 flatten + 直接 grep 误报率过高（482/490），需按 i18n 实例实际前缀重扫，本轮未交付。
2. **Mock 掉 SUT / setup 吞错**：启发式扫描未做，如需人工抽检请聚焦 `*EndpointTest`。
3. **过时断言**：未做 git blame 比对"修过 bug 但测试没跟上"。
4. **低代码组件注册**：`lowcode/render/apply-overlays.ts` 只注册了 `error-state` 一个 componentType；其余组件类型应在 `node-view.ts` / `use-lowcode-page.ts`，本轮未逐一比对注册与使用。
5. **扫描器误报**：初筛 436 条 Java + 6 条前端问题，人工复核后真阳性 1 条；其余为 MockMvc `.andExpect`、ArchUnit `.check()`、多行 AssertJ、helper 内部断言等已知模式被正则漏识别，已在 1.3 列示。

---

## 五、交付物

- 本报告：`audit-evidence/feature-audit-20261028.md`
- 原始扫描 JSON：
  - `audit-evidence/_test-quality-raw.json`
  - `audit-evidence/_feature-audit-raw.json`
  - `audit-evidence/_i18n-unused.json`
- 扫描脚本（可复跑）：
  - `audit-evidence/_scan_tests.py`
  - `audit-evidence/_scan_features2.py`
  - `audit-evidence/_scan_i18n.py`
