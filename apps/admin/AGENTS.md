# 管理后台开发指引 — apps/admin/

## 技术栈

- **框架：** Vue 3.5 + TypeScript (严格模式)
- **UI 库：** Element Plus 2.9
- **构建工具：** Vite 6
- **状态管理：** Pinia 4
- **样式：** UnoCSS (原子化 CSS)
- **图表：** ECharts 5 + vue-echarts
- **测试：** Vitest (单元) + Playwright (E2E)
- **监控：** Sentry

## 构建命令

```bash
# 在项目根目录
pnpm dev:admin         # 管理后台开发模式 → http://localhost:3100
pnpm build:admin       # 管理后台生产构建

# 在 apps/admin/ 目录
pnpm dev               # 等同于 dev:admin (Vite dev server, 端口 3100)
pnpm build             # vue-tsc 类型检查 + vite build
pnpm preview           # 预览生产构建 (端口 3100)
pnpm test              # 运行单元测试 (vitest)
pnpm test:watch        # watch 模式
pnpm lint              # ESLint 检查并修复
pnpm type-check        # vue-tsc 类型检查
pnpm e2e               # Playwright E2E 测试
pnpm e2e:ui            # Playwright 带 UI 模式
```

## 目录结构

```
src/
├── main.ts            ← 应用入口
├── App.vue            ← 根组件
├── api/               ← API 调用层
│   ├── index.ts       ← API 统一导出
│   ├── core.ts        ← Axios 实例和拦截器
│   └── modules.ts     ← 按模块组织的 API 方法
├── router/            ← Vue Router 路由配置
│   └── index.ts
├── stores/            ← Pinia 状态管理
│   ├── app.ts         ← 应用全局状态
│   ├── auth.ts        ← 认证状态
│   └── index.ts
├── views/             ← 页面视图 (按功能模块)
│   ├── dashboard/     ← 数据看板
│   ├── content/       ← 内容管理
│   ├── user/          ← 用户管理
│   ├── page-builder/  ← 页面搭建器
│   │   └── registry/  ← 组件注册表
│   ├── mini-program/  ← 小程序管理
│   └── ...
├── components/        ← 共享组件
├── composables/       ← 组合式函数
├── layout/            ← 布局组件
├── styles/            ← 全局样式
└── utils/             ← 工具函数
```

## 编码约定

### 页面组件

```vue
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'

const loading = ref(false)
const tableData = ref<User[]>([])
const pagination = ref({ current: 1, pageSize: 20 })

async function fetchData() {
  loading.value = true
  try {
    const res = await userApi.list({
      page: pagination.value.current,
      size: pagination.value.pageSize,
    })
    tableData.value = res.data.records
  } catch {
    ElMessage.error('加载失败')
  } finally {
    loading.value = false
  }
}

onMounted(fetchData)
</script>

<template>
  <el-card>
    <el-table :data="tableData" v-loading="loading">
      <el-table-column prop="name" label="名称" />
      <el-table-column prop="status" label="状态" />
    </el-table>
    <el-pagination
      v-model:current-page="pagination.current"
      :page-size="pagination.pageSize"
      @current-change="fetchData"
    />
  </el-card>
</template>
```

### API 调用

```typescript
// api/modules.ts
import { request } from './core'

export const userApi = {
  list: (params: ListParams) =>
    request.get<PageResult<User>>('/admin/users', { params }),

  updateState: (userId: number, state: number) =>
    request.put(`/admin/users/${userId}/state`, { state }),
}
```

- 所有 API 在 `api/modules.ts` 中按模块组织
- `core.ts` 配置 axios 实例、JWT Token 注入、错误拦截
- 管理后台 API 路径以 `/admin/` 开头

### 路由

- 路由配置在 `router/index.ts`
- 需要认证的页面添加 `meta: { requiresAuth: true }`
- 管理员页面添加 `meta: { requiresAdmin: true }`

### 状态管理

```typescript
// stores/auth.ts
import { defineStore } from 'pinia'
import { ref, computed } from 'vue'

export const useAuthStore = defineStore('auth', () => {
  const token = ref('')
  const user = ref<AdminUser | null>(null)
  const isAdmin = computed(() => user.value?.role === 'admin')

  return { token, user, isAdmin }
})
```

## 测试

### 单元测试 (Vitest)

```bash
pnpm test              # 运行所有单元测试
pnpm test:watch        # watch 模式
```

- 测试文件：`*.spec.ts`，与源文件同目录
- 配置文件：`vitest.config.ts`
- 设置文件：`vitest.setup.ts`

### E2E 测试 (Playwright)

```bash
pnpm e2e               # 运行 E2E 测试
pnpm e2e:ui            # Playwright UI 模式
pnpm e2e:install       # 安装浏览器 (首次运行)
```

- 测试文件：`e2e/*.spec.ts`
- 配置文件：`playwright.config.ts`

## 注意事项

- 管理后台运行在端口 3100，后端 API 在 8082
- 构建前会自动运行 `vue-tsc` 类型检查
- 使用 Element Plus 组件，不要引入原生 HTML 表单元素
- 图表使用 vue-echarts 封装，参考 `views/dashboard/`
- 页面搭建器组件注册在 `views/page-builder/registry/`
