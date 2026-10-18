# 项目长期约定（MEMORY）

## SpotBugs 防御性拷贝写法（EI_EXPOSE_REP / EI_EXPOSE_REP2）
record 紧凑构造器里的 `List.copyOf`/`Set.copyOf` 必须写成**无 if 分支的一行赋值**：
```java
items = items == null ? null : List.copyOf(items);
```
写成 `if (items != null) { items = List.copyOf(items); }` 时，`-Pci` 的 SpotBugs 只认"条件分支拷贝过"，对访问器仍报 EI_EXPOSE_REP。`feige-bootstrap/v2-spotbugs-excludes.xml` 是兜底，但不依赖它。

## 门禁预期红（非代码缺陷，CI 里别误判）
- `run-closure-gates.mjs` 的 `strict-config: FAIL`：开发沙箱未注入生产密钥，`verify-deploy.ps1` fail-closed。57 项实质检查 PASS，仅 3 条 FAIL 全指向缺失/占位生产密钥与 TRUSTED_PROXY_PREFIXES。
- `alert-delivery: BLOCKED_EXTERNAL`：无 docker daemon。
- `check-ledger-intact.mjs` 报"ref HEAD 不存在"：沙箱禁 Node `spawnSync('git')`（EBUSY）；shell 直接 `git` 正常，gate 在 CI 无此问题。

## 依赖面
`pnpm audit --prod` 报的多为构建/webpack-dev-server/Taro/SSR 工具链漏洞（dev-only，非 SPA 运行时）。修法是 `package.json` 里 `pnpm.overrides` 钉补丁版。`braces<=3.0.3`（GHSA-vfj7-8cjw-p6xm）无上游补丁（`patched:<0.0.0`），暂不可修。

## 契约测试
`packages/api-contract/tests/contract.spec.ts` 以硬编码 `ROUTE_TABLE` 镜像 openapi.yaml。新增路由时必须同步：ROUTE_TABLE 条目 + `TABLE_OPERATIONS.length`、`TABLE_WRITE_COUNT`、`requestBodies.length` 三处派生计数（"不多不少/规模正确"四个测试会判红）。游标分页的 `total` 是合法字段，不在 FORBIDDEN_PAGINATION_FIELDS 内。

## 管理端 i18n（admin/v2 视图）
- **分工铁律**：只本地化 `<template>` 文本节点/静态属性 → t()；**脚本侧动态提示（ElMessage/ElMessageBox/校验 warning）与域状态文案（STATE_LABELS/ACTION_TEXT/PLAN_LABELS 等）保留中文**（与 feedback/riders 既有约定一致；`check-frontend-bugs.mjs` 也只扫模板文本）。spec 里已本地化字符串**按键名断言**（恒等 mock `vi.mock('vue-i18n', () => ({ useI18n: () => ({ t: (s) => s }) }))`）。
- **源文件**：`packages/i18n/src/locales/<lang>/admin.json`（CRLF+2 空格，模块即事实源）。改完必跑 `node scripts/aggregate-locales.cjs`，再造聚合 `<lang>.json` 与 dist。
- **写完必跑 6 门禁**：`check-missing / check-params / check-modules / check-registry-labels / check-translation-placeholders / check-editor-keys`。placeholders 逐条点名译文里的简体残留（zh-TW：台→臺、只→隻、佣金→傭金、占→佔、平台→平臺；ja-JP：跑腿→お使い、员→会員），别攒最后一起修。ja-JP 整库带 `@review: needs-native-review`。
- 2026-10-17 已完成全套本地化（12 视图），`check-frontend-bugs` 0 错误 0 提示。
