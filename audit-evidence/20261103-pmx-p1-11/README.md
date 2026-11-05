# PMX-P1-11 证据：通知类目空页 + hasMore

- 日期：2026-11-03
- 基线：`0ff6a057`（main）

## 改动

- `NotificationsPanel.load()`：本页合并结果为空但 `anyHasMore=true` 时保持 `success`，
  底部渲染“加载更多”，不再进入 empty 死路（`loadMore` 的前置条件是 success）。
- `loadMore()` 结束：翻到到底仍为空且无下一页时才转 `empty`。
- 新增 `NotificationsPanel.spec.ts`（2 例：首屏空+hasMore 可继续翻页；到底为空才 empty）。

## 读数

- 新增用例：`pnpm -C apps/mini-program exec vitest run src/v2/pages/shared/NotificationsPanel.spec.ts`
  → 2/2 通过。
- mini 全量：`pnpm -C apps/mini-program test` → `Test Files 150 passed; Tests 1950 passed`（本卡改动前基线；
  随后钱包页改动只影响 wallet 两 spec，已单跑 40/40）。

## 未验证

- 真机 weapp 构建产物回看未跑（本卡为纯状态机分支修正，无样式/组件结构变化）。

## 回滚

纯代码。
