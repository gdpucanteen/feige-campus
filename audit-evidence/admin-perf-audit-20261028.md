# 管理后台性能专项审查报告（admin V2）

- 日期：2026-10-28
- 范围：`apps/admin/src/v2/`（ orders / users / funds-ledger / audit-logs / dashboard / page-editor-v3 ）+ `apps/admin/src/router`、`apps/admin/vite.config.ts`
- 方法：代码走读取证（无真机压测）。**压测状态：未实测**——未启动浏览器做 FPS/LCP 采样，以下结论基于静态结构证据。
- 纪律：改性能不改行为；只碰管理后台目录。

## 一、现状基线（证据）

### 1. 路由 / 打包
- 全部业务路由 `() => import(...)` 懒加载（`src/router/index.ts` 46 条路由无一静态引入）。✓
- Element Plus 经 `unplugin-vue-components` 按需引入（`vite.config.ts`），main.ts 无全量 `app.use(ElementPlus)`。✓
- echarts 按需 `echarts/core` + 注册图表/组件/SVG renderer（`dashboard/index.vue:307-320`）；`manualChunks` 已把 echarts 拆成 charts/components/renderers/core 四块 + zrender 独立 + vendor 框架块（vite.config.ts R-27 交接注释）。✓
- `chunkSizeWarningLimit: 500`（已恢复 Vite 默认真实信号，未静音）。✓

### 2. 大数据量表格（orders / users / audit-logs / funds-ledger / 11+ 列表页）
- 统一走 `shared/useCursorList.ts`：游标分页 `DEFAULT_LIMIT = 20`、行用 `shallowRef`（不为每行建代理，`useCursorList.ts:72`）、代次防竞态（reload/loadMore 交叉时旧页整页丢弃，`:108-170`）、`v-loading` 相位分离。✓
- **无虚拟滚动**：行随「加载更多」按钮在客户端累积，el-table 全量渲染累积行。点 N 次加载更多 = 20N 行 DOM。

### 3. 图表（dashboard 大屏）
- 实例复用：`ensureChart()` 仅在 DOM 元素被 v-if 重建时才 dispose+init（`dashboard/index.vue:614-619`）；6 个图全部 `onBeforeUnmount` dispose（`:1116-1133`）。✓
- 45s 轮询仅大屏模式启动，且 `document.visibilityState === 'visible'` 才发请求（`:868-873`）；退出大屏/卸载时 `clearInterval`。✓
- `setOption(option, true)` 全量替换数据但不重建实例；SVG renderer。✓
- resize：window resize 监听 + 卸载摘除（`:1111-1117`）。✓

### 4. 低代码编辑器（page-editor-v3）
- 文档 COW 历史：`commit()` 整克隆整替换（`useLowcodeDocument.ts:296-318`），剪贴板 shallowRef。✓
- 画布是 iframe 隔离渲染（`index.vue:411` `v-if="page && canvasMode === 'iframe'"`），画布重绘不进 Vue 树。✓

## 二、发现与处置

| # | 发现 | 证据 | 处置 |
|---|------|------|------|
| P1 | 树面板模板内按区域重复全量 filter：`v-for="row in treeRenderRows.filter(c => c.regionId === region.id)"`——每个区域每次重渲染都 O(N) 扫整棵树，树搜索打字/选中态变化时整面板重渲染，成本 R×N/次 | `page-editor-v3/index.vue` 原 :308 | **已修**：提 `rowsByRegion = computed<Map<string, TreeRow[]>>`（按 regionId 预分组一次），模板改 `rowsByRegion.get(region.id) ?? []`。行为不变（同行同序），渲染期过滤从 R×N 降为 0 |
| P2 | 表格行随加载更多累积、无虚拟滚动 | useCursorList.ts:156 | **不修**（见下） |
| P3 | 文档 `page = ref(...)` 深层响应式，每次 commit 整文档代理化 | useLowcodeDocument.ts:272 | **不修**（见下） |

## 三、未实施项与理由

1. **列表虚拟滚动（el-table-v2 迁移）**：当前游标 20/页 + 加载更多是刻意的管理端 UX（深翻页由服务端游标承接，不要求一次渲染上千行）。无实测卡顿证据，且 el-table-v2 迁移是结构级改动（列插槽/固定列/loading 全部重写），违反"改性能不改行为"。**建议**：若后续实测深翻 500+ 行卡顿，再对 orders/users 两页做 el-table-v2 试点。
2. **`page` ref → shallowRef 重构**：COW 语义下所有编辑都经 clone+整替换，shallowRef 可省每次 commit 的整树代理化；但 `nodeSummaries/pageSettings/byteSize` 等 computed 均读 `page.value`，收益在百节点级文档约亚毫秒~数毫秒，而 102KB spec 全绿下动文档核心态风险不对等。列为后续候选。
3. **真机压测**：本轮未启动浏览器采样 FPS/LCP/TTI。**压测状态：未实测**。基线结论均为静态结构证据。

## 四、验证

- `pnpm --filter @feige/admin type-check`（vue-tsc --noEmit）：**通过**（exit 0）。
- `npx vitest run src/v2/views/page-editor-v3 src/v2/views/nav-config src/v2/views/shared/style-order.spec.ts`：**15 文件 267 测试全过**（含 page-editor-v3/index.spec 74 测试、useLowcodeDocument.spec 74 测试）。
- `node scripts/v2/assert-v2-only.mjs`：通过（hits=0）。
- `node scripts/v2/check-contract-sync.mjs`：通过（本轮无契约变更）。
