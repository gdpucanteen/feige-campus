# R-15 第一刀证据：小程序 Pinia 最小 store（session/locale）+ 单页接入

- 日期：2026-10-22
- 执行：frontend-contract（Lead 指派）
- 任务：`task-34`（R-15 第一刀、行为不变）
- 决策依据：`audit-evidence/20261020-remediation-ledger/P2-STRUCTURAL-DECISIONS.md` §R-15

## 1. 依赖引入（离线）

`apps/mini-program` 原本无 Pinia。离线安装成功（pnpm store 已有 `pinia@4.0.2`，与 admin 同版本）：

```bash
pnpm --filter @feige/mini-program add pinia@4.0.2 --offline
# ... Done in 3.7s  → apps/mini-program/package.json: "pinia": "4.0.2"
# 根 pnpm-lock.yaml 同步（importer 增加 pinia；无新增远端下载）
```

未发生网络失败，因此**未使用** reactive 单例过渡方案；如离线失败本应按任务要求改用"Vue reactive 单例 +
Pinia API 兼容最小封装"并如实报告。

## 2. 新增/修改文件

| 文件 | 作用 |
|---|---|
| `src/v2/stores/pinia.ts` | 应用级 Pinia 实例（模块级 `setActivePinia`）；app.ts `app.use(appPinia)` |
| `src/v2/stores/locale.ts` | `useLocaleStore`：`current` = i18n `locale` ref 的 computed（同源），`setLocale` = i18n 单点 |
| `src/v2/stores/session.ts` | `useSessionStore`：token 指纹（FNV-1a，不可逆）/登录态/租户缓存键，**只内存态** |
| `src/v2/stores/locale.spec.ts` | 单一状态源、跨页共享、allowlist、单点持久化（4 tests） |
| `src/v2/stores/session.spec.ts` | token 指纹不落盘/不泄露、无第二套 token 存储、内存态 reset（5 tests） |
| `src/app.ts` | 创建 app 后挂载 Pinia（不改变根组件 options 形态） |
| `src/app.spec.ts` | 适配：原「不装 V1 插件」→ 断言只安装 Pinia |
| `src/app-failure-surface.spec.ts` | mock app 补最小 `use` 形状（R-15 入口需要） |
| `src/v2/pages/settings/index.vue` | **跨页场景接入**：语言切换改经 `useLocaleStore()`（其余页面未迁） |

## 3. 边界与不变量（为什么不双写/不建第二套 token 存储）

- **locale 单一状态源**：`locale.ts` 不持有 `ref`，`current` 是 i18n `locale` 的 computed；`setLocale`
  直接调 `i18n.setLocale`（唯一位于 `feige.mini.locale` 的持久化点）。语言切换对所有页面即时生效。
- **session 无第二套 token 存储**：只调用既有 `currentAccessToken()`（Taro storage 同源键
  `v2_access_token`）读取并计算指纹；`viewer/tenantCacheKey` 仅内存；不写任何新 storage key。
- **App 根组件形态不变**：仍为纯 options 对象 + `app.use(appPinia)`（Taro Vue3 根组件覆盖 render 的
  约束不受影响）。

## 4. 跨页场景与 spec

场景：**设置页切换语言 → 全站（含其它页面的 store 消费方）立即生效，刷新后保持**。

spec 断言（`locale.spec.ts`）：
1. `store.current === i18n.locale.value`（无第二份状态）；
2. 两个"页面"（同一 Pinia 下两个 `useLocaleStore()` 调用）是同一实例，A 切换后 B 立即看到（跨页）；
3. 非法语言被 allowlist 拒绝且不改变当前语言；
4. 切换只写 `feige.mini.locale` 一个 key（store 不另写 storage）。

设置页已接 store（`@tap="localeStore.setLocale(...)"`、`activeLocale = localeStore.current`），
既有 11 个页面级用例全绿（含语言切换断言）。

## 5. 验证（2026-10-22）

```bash
pnpm --filter @feige/mini-program exec vitest run     # 101 files / 1463 tests 全绿
pnpm --filter @feige/mini-program exec vue-tsc --noEmit   # exit 0
pnpm --filter @feige/i18n test                        # 8 项全 ✅（17412 键参数一致）
```

- 基线（改动前）：99 files / 1454 tests；本轮新增 2 个 store spec（9 tests）+ 入口适配，
  总数 101 files / 1463 tests 全绿。
- `i18n.spec.ts` 62 tests 仍全绿（模板 0 中文、脚本仅 3 条登记例外）。

## 6. 下一批建议（第二刀）

1. 只读消费方接入（不改行为）：`feed` / `profile` / `dm-list` 读取 `localeStore.current` 或
   `sessionStore.authenticated`（替换各自局部 ref），逐页跑页面 spec。
2. session 真实写入方接入：登录成功（auth）后 `markViewer` + `syncFromStorage`；401/登出后 `reset`。
3. 第三 store（`draftStore`）替代发布/编辑页之间 event bus —— 需先有草稿恢复 spec，再迁页面。
4. 禁止：同一状态在 store 与页面 ref 双写；新增第二 token storage；在 store 内直接写 storage。
