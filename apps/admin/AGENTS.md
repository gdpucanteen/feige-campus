# 管理后台开发指引 — apps/admin/

## 技术栈

- **框架：** Vue 3.5 + TypeScript (严格模式)
- **UI 库：** Element Plus 2.14
- **构建工具：** Vite 8
- **状态管理：** Pinia 4
- **样式：** 原生 CSS / `<style scoped>`（不再使用 UnoCSS）
- **图表：** ECharts 6 + vue-echarts
- **测试：** Vitest 4 (单元) + Playwright 1.62 (E2E)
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
├── main.ts            ← 应用入口（V2-only）
├── App.vue            ← 根组件
├── router/            ← Vue Router 路由配置（index.ts）
├── stores/            ← Pinia 状态管理（app.ts / index.ts）
├── layout/            ← 布局组件
├── styles/            ← 全局样式
├── utils/             ← 工具函数
└── v2/                ← 全部 V2 业务代码（唯一交付面）
    ├── api/           ← V2 请求核心与模块（client.ts / auth.ts / admin.ts / …）
    ├── shared/        ← 权限、SSE 通知等共享逻辑
    └── views/         ← 页面视图（dashboard/、page-editor-v3/、orders/ …）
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
// src/v2/api/admin.ts（V2：类型一律来自 packages/api-contract 生成物）
import { request } from './client'

export const userApi = {
  list: (params: ListParams) =>
    request.get<PageResult<User>>('/api/v2/admin/users', { params }),

  updateState: (userId: string, state: number) =>
    request.put(`/api/v2/admin/users/${userId}/state`, { state }),
}
```

- 请求核心在 `src/v2/api/client.ts`：`/api/v2` 前缀、写操作自动幂等键、401 单飞刷新、错误体为 `$Error`（无 V1 `CommonResult` 信封）
- 模块 API 在 `src/v2/api/`（`admin.ts` / `auth.ts` / `session.ts` / `device.ts` …），类型取自 `packages/api-contract` 生成物
- 管理后台 API 路径以 `/api/v2/admin/**` 开头；租户上下文只能来自 access token，请求体/查询参数不得出现 `schoolId`

### 路由

- 路由配置在 `router/index.ts`
- 需要认证的页面添加 `meta: { requiresAuth: true }`
- 管理员页面添加 `meta: { requiresAdmin: true }`

### 状态管理

```typescript
// src/stores/app.ts（实际存在的 Pinia store；会话状态在 src/v2/api/session.ts 管理）
import { defineStore } from 'pinia'
import { ref } from 'vue'

export const useAppStore = defineStore('app', () => {
  const sidebarCollapsed = ref(false)
  const unreadCount = ref<number | null>(0)
  return { sidebarCollapsed, unreadCount }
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
- 图表使用 vue-echarts 封装，参考 `src/v2/views/dashboard/`
- 页面搭建器在 `src/v2/views/page-editor-v3/`（注册表描述/标签完整性由同目录 `registry-descs.spec.ts`、`registry-labels.spec.ts` 与 `scripts/check-registry-raw-render.mjs` 看守；V1 `views/page-builder/registry/` 已删除）
