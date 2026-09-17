# 小程序开发指引 — apps/mini-program/

## 技术栈

- **框架：** Taro 4.2 + Vue3 组合式 API
- **语言：** TypeScript (严格模式)
- **状态管理：** Pinia 4
- **目标平台：** 微信小程序 (weapp)、H5
- **构建工具：** Taro CLI + Babel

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
pnpm test              # 运行单元测试 (vitest)
pnpm lint              # ESLint 检查并修复
pnpm type-check        # TypeScript 类型检查
```

## 目录结构

```
src/
├── app.ts             ← 应用入口
├── app.config.ts      ← 全局配置 (页面路由/TabBar)
├── pages/             ← 主包页面
│   ├── index/         ← 首页
│   ├── content-detail/← 内容详情
│   ├── publish/       ← 发布内容
│   ├── login/         ← 登录
│   └── ...
├── package_ai/        ← AI 分包 (AI 聊天、RAG)
├── package_cross/     ← 跨功能分包
├── package_errand/    ← 跑腿订单分包
├── package_misc/      ← 杂项分包
├── package_rating/    ← 评价分包
├── package_schedule/  ← 课程表分包
├── package_trade/     ← 交易分包 (二手、兑换)
├── components/        ← 共享组件
├── composables/       ← 组合式函数
├── services/
│   └── api/           ← API 调用层
│       ├── core.ts    ← Axios 实例和拦截器
│       ├── content.ts ← 内容相关 API
│       └── ...
├── stores/            ← Pinia 状态管理
├── assets/            ← 静态资源
└── utils/             ← 工具函数
```

## 分包约定

小程序使用分包加载，每个 `package_*/` 是一个独立分包：

- 主包 (`pages/`) 控制在 2MB 以内
- 每个分包独立按需加载
- 新增功能优先考虑放入对应分包
- 分包内页面路径格式：`package_xxx/pages/xxx/index`

## 编码约定

### 页面组件

```vue
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import Taro from '@tarojs/taro'

// 响应式数据
const loading = ref(false)
const data = ref<Item[]>([])

// 生命周期
onMounted(async () => {
  await fetchData()
})

// 方法
async function fetchData() {
  loading.value = true
  try {
    data.value = await contentApi.getHomeContents()
  } catch (e) {
    Taro.showToast({ title: '加载失败', icon: 'none' })
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <view class="page">
    <!-- 使用 Taro 内置组件 (view, text, image) -->
    <view v-for="item in data" :key="item.id">
      <text>{{ item.title }}</text>
    </view>
  </view>
</template>
```

### API 调用

```typescript
// services/api/content.ts
import { request } from './core'

export const contentApi = {
  getHomeContents: (schoolId: number) =>
    request.get<Content[]>('/content/home', { params: { schoolId } }),

  publishContent: (data: ContentPublishDTO) =>
    request.post('/content/publish', data),
}
```

- 所有 API 调用通过 `services/api/` 统一管理
- `core.ts` 配置 axios 实例、请求/响应拦截器、JWT Token 注入
- 错误在拦截器中统一处理

### 状态管理

```typescript
// stores/user.ts
import { defineStore } from 'pinia'
import { ref, computed } from 'vue'

export const useUserStore = defineStore('user', () => {
  const token = ref('')
  const userInfo = ref<UserInfo | null>(null)
  const isLoggedIn = computed(() => !!token.value)

  function login(newToken: string) {
    token.value = newToken
  }

  return { token, userInfo, isLoggedIn, login }
})
```

- 使用 Pinia 组合式 API (setup 函数风格)
- Store 文件放在 `stores/` 目录

### 样式

- 使用 rpx 单位适配不同屏幕
- 全局样式在 `app.scss`
- 页面样式使用 `<style scoped>`
- 避免内联样式

## 测试

```bash
pnpm test              # vitest 单元测试
```

- 测试文件：`*.spec.ts`，与源文件同目录
- 组件渲染测试使用 `@testing-library/vue`
- API 测试 mock `services/api/` 模块

## 注意事项

- 小程序不支持 DOM API，使用 Taro API (Taro.getStorageSync 等)
- 页面跳转使用 `Taro.navigateTo()` 或 `<navigator>` 组件
- 图片使用 `<Image>` 组件，不是 `<img>`
- 条件编译：使用 Taro 的 `process.env.TARO_ENV`
