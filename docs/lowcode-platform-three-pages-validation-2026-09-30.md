# 三个真实页面技术验证（阶段六交付说明）

- **日期**：2026-09-30
- **分支**：`codex/lowcode-platform-foundation`
- **运行时宿主**：`apps/mini-program/src/v2/pages/lowcode/index.vue`（路由 `/v2/pages/lowcode/index?pageKey=<pageKey>`，双端同构，已注册 app.config 主包）
- **组合式**：`apps/mini-program/src/v2/lowcode/render/use-lowcode-page.ts`

## 1. 本阶段落地的代码链路（首条端到端链路）

```
页面进入/回前台（useDidShow）
  → runtime-page-store.fetch(pageKey)            §7.4 取数/降级
  → validateLowcodePageSchema + 注册表红线复核     运行时复核
  → 数据绑定：data-source-fetcher（白名单投影）     §6.2
      overlay 到目标节点 props（items 数组 / 标量取首条）
  → 区域渲染（stack/row/grid → flex，region-style）
      → LowcodeNode 分发渲染（阶段二组件层）
  → 事件 → createActionRunner（动作白名单/登录闸门/原生动作）  §6.1
  → 失败可见：fallback-safe / fallback-stale 横幅、dataErrors、renderIssues
```

三页入口 = 模板 pageKey：`home`（campus-home-v1）、`activity-detail`（activity-detail-v1）、`product-detail`（product-detail-v1）。详情页上下文（activityId/listingId）来自路由查询参数，且受数据源注册表 contextParams 模式约束。

## 2. 与手册 §8.4 验收矩阵的对照（如实标注）

| 项目 | 代码链路 | 真实证据 |
|---|---|---|
| Schema 拉取与校验 | ✅ store + 运行时复核 | jsdom 6 例（含篡改回退） |
| 主题与样式 | ✅ token 解析 + 归一化（theme-campus-default-v1） | 单测；**双端截图未产生** |
| 组件渲染 | ✅ 7 个基础组件 + 未实现组件显式降级 | 单测；**录屏未产生** |
| 站内跳转 | ✅ navigate 白名单 + 登录闸门 + 原生动作 | 执行器 11 例；**点击录屏未产生** |
| 数据绑定 | ✅ 白名单投影 overlay | 单测（含卖家字段剥离）；**脱敏响应截图未产生** |
| 加载/空/错误态 | ✅ loading/兜底/数据错误横幅 | 单测；**三态截图未产生** |
| 发布后新版本可见 | ✅ releaseId 换版判定 | store 测试；**staging 演练未执行** |
| 回滚 | ✅ 服务端管道（阶段五）+ 端侧回退 | 服务端测试；**演练未执行** |
| 越权/恶意配置拦截 | ✅ 四层校验 + 恶意用例矩阵 | 契约/运行时测试输出 |
| 性能预算 | ❌ 未测（Lighthouse/真机数据无） | 登记为待办 |

**结论：本阶段交付的是"代码链路闭环 + 可重复的单测证据"；手册 §13 的完成定义（真机可点击、staging 演练、录屏截图、性能数据）在本环境不可产出，全部如实登记为未验证。**

## 3. 真机/staging 验证清单（需要运行环境后逐项执行）

1. `docker-v2/docker-compose.yml` 起 staging（MySQL/Redis/RabbitMQ/后端/nginx），迁移至 V40+。
2. 管理后台 `/v2/editor-v3` 从三模板各建一页（改主题色/Banner 高度/图标/文案/跳转）→ 保存草稿。
3. 「页面发布(V2)」对三页各执行 PUBLISH（观察回执 PENDING→PUBLISHED 需要 worker——**当前 worker 缺位**，发布停留在受理态，运行时端点只服务 PUBLISHED；staging 验证前需先落地 markResult 触达路径或临时 SQL 置位，二选一，需 PM/后端拍板）。
4. H5：`pnpm build:h5` + nginx 挂载 → 登录后访问 `/v2/pages/lowcode/index?pageKey=home` 逐项点击录屏（§8.1 操作清单）。
5. 真机 weapp：预览版扫码同路径验证（§8.2/§8.3 清单：未登录点报名→登录后继续；原生购买入口点击→进入原生交易页；回滚后入口仍可用）。
6. 弱网/断网/缓存过期三态；发布新版本→下次进入可见；回滚→恢复。
7. Lighthouse（H5）与真机性能面板数据归档 `audit-evidence/`。

## 4. 已登记的代码级边界

1. **assetId→URL 解析器未接线**（对象存储域名清单属阶段四/五遗留）：图片组件当前按失败占位渲染，不伪装加载成功。
2. **数据列表条目级动作**（点击列表某一项带其 id 跳转）需要 3.1 schema（条目上下文参数），v3.0 不支持——数据区点击当前只能触发节点级动作。
3. grid 布局以 flex-wrap 近似（weapp 兼容性优先），子项等宽分栏登记为 3.1。
4. share 在双端均为引导性降级（右上角菜单/navigator.share 未接）。
5. 发布幂等缺口（阶段五登记）在真机验证前必须解决，否则 §8.2 的"发布、回滚并再次验证"会产生重复 release 行。

## 5. 测试与门禁

- 低代码测试 56/56（新增 useLowcodePage 10 例：加载状态机/绑定 overlay/上下文参数/兜底链/动作分发/渲染问题上报/regionStyle/主题解析）。
- vue-tsc 本任务文件 0 错误；eslint 0 错误。
- mini 全量测试与 weapp 构建结果见 `audit-evidence/lowcode-phase6-*.txt`。
