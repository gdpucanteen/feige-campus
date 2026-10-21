# 小程序开发指引 — apps/mini-program/

## 技术栈

- **框架：** Taro 4.3 + Vue3 组合式 API
- **语言：** TypeScript (严格模式)
- **API 层：** 自研 V2 client（Taro.request 传输，契约类型来自 `packages/api-contract` 生成物）
- **目标平台：** 微信小程序 (weapp)、H5
- **构建工具：** Taro CLI + Babel

> V1 页面与 API 层已随 V1 后端整体下线删除，本应用为 **V2-only**：只调 `/api/v2/**`。

## 构建命令

```bash
# 在项目根目录
pnpm dev:mini          # 小程序开发模式 (watch)
pnpm build:mini        # 小程序生产构建

# 在 apps/mini-program/ 目录
pnpm dev               # 等同于 dev:mini
pnpm dev:weapp         # 微信小程序 watch
pnpm dev:h5            # H5 开发模式
pnpm build             # 微信小程序构建
pnpm build:weapp       # 等同于 build
pnpm build:h5          # H5 构建
pnpm test              # 运行单元测试 (vitest + coverage)
pnpm lint              # ESLint 检查并修复
pnpm type-check        # TypeScript 类型检查
```

## 目录结构

```
src/
├── app.ts             ← 应用入口（V2-only，仅挂载根组件）
├── app.config.ts      ← 全局配置 (页面路由/TabBar，只注册 v2/pages/**)
├── app.vue            ← 应用外壳
├── v2/                ← 全部页面与 API 层
│   ├── pages/         ← 15 个主包页面（feed/dm-list/profile 为 tabBar 三入口）
│   │   └── shared/page-utils.ts ← 五态/错误码文案/金额时间格式化
│   └── services/api/  ← V2 client（/api/v2，401 单飞刷新、幂等键、游标分页）
│       ├── client.ts  ← 请求核心 + token store
│       ├── content.ts / identity.ts / money.ts / trade.ts / device.ts
├── assets/tab/        ← tabBar 图标
└── theme.json         ← 暗色模式主题
```

## 页面与导航约定

- 无分包：15 个页面全部在主包，路径格式 `v2/pages/<name>/index`（主包体积增长需关注，分包方案见
  `docs/mini-program-v2-remediation-execution-plan-2026-09-29.md` T6.1）
- 页面间跳转使用绝对路径 `Taro.navigateTo({ url: '/v2/pages/xxx/index?...' })`
- tabBar：feed（广场）/ dm-list（消息）/ profile（我的）
- 新增页面必须同步注册进 `src/app.config.ts`（`src/config-build-manifest.spec.ts` 会校验注册与静态导航目标一致）

## 编码约定

### 页面组件

```vue
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import Taro from '@tarojs/taro'
import { feedPager } from '../../services/api/content'
import { errorTextOf, type PagePhase } from '../shared/page-utils'

// 五态：loading / empty / error / success / submitting
const state = ref<PagePhase>('loading')

onMounted(async () => {
  try {
    /* ... */
    state.value = 'success'
  } catch (e) {
    errorText.value = errorTextOf(e)
    state.value = 'error'
  }
})
</script>
```

### API 调用

- 全部通过 `src/v2/services/api/` 走 `/api/v2` 协议（无 V1 `CommonResult` 信封，成功响应即业务体）
- 类型一律取自 `packages/api-contract/generated/typescript/schema`，禁止手写接口形状
- 请求体/查询参数出现 `schoolId` 会被 client 直接拒绝（租户上下文由令牌决定）
- 写操作自动带幂等键；401 并发只刷新一次

### 样式

- 使用 rpx 单位适配不同屏幕
- 页面样式使用 `<style scoped>`，无全局设计系统依赖
- 避免内联样式

## 测试

```bash
pnpm test              # vitest 单元测试
```

- 测试文件：`*.spec.ts`，与源文件同目录
- 页面测试直接渲染页面组件并 mock `services/api/` 模块

## 注意事项

- 小程序不支持 DOM API，使用 Taro API (Taro.getStorageSync 等)
- 图片使用 `<Image>` 组件，不是 `<img>`
- 条件编译：使用 Taro 的 `process.env.TARO_ENV`
- API 地址/客户端版本单一来源在 `config/index.ts` 的 `defineConstants`（按 TARO_ENV/NODE_ENV 与
  `TARO_APP_API` 环境变量解析；H5 默认空串=同源反代部署），不读 .env
- **i18n（2026-10-22 更新）**：R-12 已结案——小程序已接入 `packages/i18n`，当前四语言 **1826 键**、
  页面模板硬编码 **0**、脚本代码级仅 3 条登记例外，`pnpm --filter @feige/i18n test` 8 道门禁常驻；
  仅剩 en 母语审校 / ja 母语翻译 backlog（见 `src/v2/i18n/remaining-hardcoded.md`）
- **上线前置**：`project.config.json` 的 `appid` 仍为 `touristappid` 占位，发布前必须替换为真实 appid
  并在微信后台配置合法域名与《用户隐私保护指引》（见执行文档 T4.1）
- **暗色模式现状**：原生导航栏/窗口/tabBar 跟随系统深色（theme.json 变量）；
  页面内容配色暂为浅色，settings 的主题选择仅 H5 端生效（T3.5 拍板，见执行文档）
