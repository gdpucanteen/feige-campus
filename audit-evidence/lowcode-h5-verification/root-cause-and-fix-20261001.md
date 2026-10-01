# H5 页面挂载缺陷：根因、修复与端到端验证证据（2026-10-01）

- **分支**：`codex/lowcode-platform-foundation`
- **结论**：根因找到并修复；H5 端到端（发布→拉取→渲染→降级）全部真实验证通过。

## 根因（排除法闭环）

**Taro 4.2.1 的 vue3 运行时靠覆盖根组件的 render 函数渲染页面列表
（`app._component.render = () => pages.slice()`）。该覆盖只对「纯 options 对象」
根组件生效；本项目用 SFC 形态（`createApp(App)` + script-setup `app.vue`），
编译产物使覆盖被架空 → 页面数组永远渲染不出来 → `ensure(pageElement)` 失败
「没有找到页面实例」→ H5 端所有页面白屏。**

排除实验（全部真实执行）：

| 变量 | 实验 | 结果 |
|---|---|---|
| Vue 版本 | 3.4.38 精确单实例 vs 3.5.40 | 均复现（排除） |
| Taro 版本 | 4.2.1 vs 4.3.0 | 均复现（排除） |
| webpack 版本 | 5.104.1 vs 5.91.0（Taro 官方声明） | 均复现（排除） |
| 路由模式 | hash vs browser | 均复现（排除） |
| CSP / plugin-html / 伺服器 | 删 CSP、删 plugin-html、静态 vs 生产 nginx | 均复现（排除） |
| 双实例 | vue / @tarojs/runtime pnpm realpaths | 单实例（排除） |
| 项目回归 | 老提交 665cd0b0（低代码工作前）dist | 同样白屏（非回归） |
| **原版基线** | **手写 vanilla Taro 4.2.1+Vue3 最小应用（SFC 根）** | **同样白屏 → 复现器** |
| **根组件形态** | **vanilla 换官方形态 `createApp({onShow(){}})`** | **✅ 页面挂载成功** |

## 修复（真项目）

- `src/app.ts`：根组件改为 `createApp({ onShow() {} })`（官方模板形态，不 import 任何 App SFC）；
  全局回调（onUnauthorized/onError/onUnhandledRejection/onPageNotFound/errorHandler）全部保留。
- `src/app.scss`：新增 `page, body { min-height: 100vh; background: var(--feige-bg); }`
  （原 app.vue 外壳 view 的样式落到页面根；token 本就挂在 :root/html/page 上）。
- `src/app.vue`：删除。
- 附带发现：Taro H5 storage 为 `{data: 值}` JSON 包装格式（`getItem` 只认包装结构）——
  端到端测试注入登录态时必须按包装格式写入裸 localStorage。

## 端到端验证（真实后端 + 已发布页面，截图在同目录）

| 步骤 | 结果 |
|---|---|
| 页面挂载（taro_page 容器 + 组件树） | ✅ `h5-published-page-rendered.png` |
| runtime 拉取（发布管道 V2 schema） | ✅ HTTP 200 ×2（页面 + 数据源） |
| 已发布内容渲染「V2 版本标题」（主题 token 生效） | ✅ 截图可辨 |
| data-list 未实现 → manifest fallback 显式降级 | ✅「该组件在此版本暂未开放」 |
| 无登录态 → §7.4 安全兜底 | ✅ `h5-safe-fallback-state.png`「页面暂时无法加载」 |
| 后端不可达 → 安全兜底（修复当天先行验证） | ✅ 同文案 |
| 发布→换版→回滚（服务端，真实 MySQL） | ✅ 见 lowcode-e2e-real-backend-20260930.txt |

## 回归

- weapp 构建 ✓（主目标不受影响）；低代码测试 56/56 ✓
- vue-tsc 本任务文件 0 错误 ✓；eslint 0 错误 ✓；assert-v2-only ✓

## 备注

- weapp 侧原 SFC 根此前亦未验证过真机渲染；本次统一为官方形态后两端同构、更安全。
- 给 H5 团队：Taro vue3 + SFC 根组件的组合即触发（issue 检索 NervJS/taro#9511/#15516/#18637 同类），
  官方模板刻意使用 options 根组件即为此因。
