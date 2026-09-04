# Bug 根因分析与防护手册

> **版本**：v1.0
> **创建日期**：2026-08-28
> **适用范围**：肥哥校园前端 Admin 项目
> **目的**：对全部 14 个已修复 Bug 进行系统性根因分析，建立防护机制杜绝 recurrence

---

## 目录

1. [Bug 分类总览](#1-bug-分类总览)
2. [根因分析详解](#2-根因分析详解)
3. [防护机制矩阵](#3-防护机制矩阵)
4. [防御性代码模板](#4-防御性代码模板)
5. [CI 门禁脚本](#5-ci-门禁脚本)
6. [Code Review 检查清单](#6-code-review-检查清单)

---

## 1. Bug 分类总览

| 编号 | Bug 描述 | 根因类别 | 严重度 | 防护手段 |
|------|---------|---------|--------|---------|
| BUG-1 | PropsPanel 缺少 `datetime-picker` 渲染分支 | 类型覆盖不完整 | P1 | CI 脚本 + TS strict |
| BUG-2 | XSS sanitize 配置不一致（style 白名单） | 安全标准不统一 | P0 | ESLint 规则 + 统一函数 |
| BUG-3 | CSS `content` 属性中误用 `t()` 函数 | 框架上下文理解不足 | P2 | CI 脚本 |
| BUG-4 | 倒计时硬编码中文文本 | i18n 遗漏 | P2 | CI 脚本 |
| BUG-5 | `useI18n` 在 `import` 之前调用 | Import 顺序错误 | P1 | ESLint `import/first` |
| BUG-6 | `borderRadius` 等缺少 `Number()` 转换 | 类型隐患 | P2 | CI 脚本 |
| BUG-7 | 全屏预览滚动逻辑不一致 | 样式管理分散 | P2 | 统一样式模板 |
| BUG-8 | Token 刷新解码逻辑未处理异常 | 异常处理遗漏 | P1 | TS strict + try-catch 模板 |
| BUG-9 | `style` 属性白名单导致 XSS 风险 | 安全标准过宽 | P0 | 统一 sanitizeHtml |
| BUG-10 | `localStorage` 存储敏感信息 | 安全架构缺陷 | P0 | 迁移至 sessionStorage + Base64 |
| BUG-11 | `PropType` 类型定义不完整 | 类型定义遗漏 | P1 | CI 脚检查类型覆盖 |
| BUG-12 | 测试用例未同步存储迁移 | 测试与实现不同步 | P1 | 测试先行流程 |
| BUG-13 | `manualChunks` 对象形式不生效 | 构建配置不当 | P2 | Code review 检查 |
| BUG-14 | `vuedraggable` 事件类型未标注 | 类型安全不足 | P2 | TS strict |

---

## 2. 根因分析详解

### 2.1 类型覆盖不完整（BUG-1, BUG-11）

**根因**：`PropType` 联合类型新增了 `datetime-picker`，但 `PropsPanel.vue` 的渲染分支未同步添加。这是一个典型的"类型定义与运行时渲染脱节"问题。

**深层原因**：
- 没有强制约束：新增 PropType 时必须同步更新 PropsPanel
- 没有编译期检测：TypeScript 无法检测 `switch/if` 是否覆盖了联合类型的所有分支

**防护措施**：
```typescript
// ✅ 在 types.ts 中新增类型后，运行 check-frontend-bugs.mjs 会检测覆盖
// ✅ 在 PropsPanel.vue 中使用 exhaustive check:
function renderProp(prop: PropDefine) {
  switch (prop.type) {
    case 'input': return <InputProp />
    case 'color-picker': return <ColorProp />
    case 'switch': return <SwitchProp />
    case 'datetime-picker': return <DateTimePickerProp />
    // ✅ 编译期会检测是否遗漏分支
    default:
      const _exhaustive: never = prop.type
      throw new Error(`未实现的 PropType: ${_exhaustive}`)
  }
}
```

### 2.2 安全标准不统一（BUG-2, BUG-9, BUG-10）

**根因**：多个组件各自调用 `DOMPurify.sanitize()` 时配置不同——有的保留了 `style` 属性白名单（允许 CSS 注入），有的没有。敏感 Token 存储在 `localStorage`（可被 XSS 持久窃取）。

**深层原因**：
- 缺乏统一的 sanitize 封装函数
- 安全决策分散在各组件中，没有集中管理
- 对 `localStorage` vs `sessionStorage` 的安全差异认知不足

**防护措施**：
- 统一 `sanitizeHtml()` 函数在 `shared.ts` 中定义
- 所有 `v-html` 必须使用该函数
- CI 脚本检测直接调用 `DOMPurify.sanitize` 的组件
- 敏感信息存储至 `sessionStorage` + Base64 编码

### 2.3 Import 顺序与代码组织（BUG-5）

**根因**：`ListBlocks.vue` 和 `MediaBlocks.vue` 中 `const { t } = useI18n()` 写在 `import` 语句之前。虽然 ES Module 的 import 会被提升，但这导致代码可读性差且容易引发理解歧义。

**深层原因**：
- 没有强制 import 排序规则
- Vue `<script setup>` 的编译行为掩盖了代码顺序问题

**防护措施**：
- ESLint 规则 `import/first: 'error'` 强制 import 在最顶部
- ESLint 规则 `vue/block-order` 强制 script → template → style 顺序

### 2.4 i18n 遗漏（BUG-3, BUG-4）

**根因**：
- CSS `content` 属性不在 Vue 模板上下文中，无法直接调用 `t()` 函数
- 倒计时显示文本硬编码中文，未使用 `t()` 函数

**深层原因**：
- 对 Vue 编译后的 CSS 执行环境理解不足
- i18n 审查未覆盖 CSS 伪元素和 JS 运行时文本

**防护措施**：
- CSS 占位符使用 `data-placeholder` 属性 + `attr()` 函数
- CI 脚本检测 `<style>` 块中的 `t()` 调用
- CI 脚本检测模板中硬编码的中文文本

### 2.5 类型转换遗漏（BUG-6, BUG-14）

**根因**：`data.borderRadius` 可能是字符串类型（从 JSON 解析得到），直接与 `'px'` 拼接导致 CSS 值异常（如 `"10px"` vs `"undefinedpx"`）。

**深层原因**：
- Vue Props 接口定义了 `Record<string, unknown>` 但运行时值的类型不确定
- 对 JSON 解析后的值类型没有防御性处理

**防护措施**：
```typescript
// ✅ 正确：Number() 包装 + 默认值
borderRadius: `${Number(data.borderRadius) || 0}px`

// ❌ 错误：直接拼接
borderRadius: `${data.borderRadius || 0}px`  // data.borderRadius 为 "10" 时结果为 "10px"，为 undefined 时为 "0px"，但为 "" 时为 "0px"（意外）
```

### 2.6 异常处理遗漏（BUG-8）

**根因**：Token 刷新逻辑中 `atob()` 解码 JWT payload 时，未处理 `atob` 可能抛出的异常（格式错误的 token）。

**深层原因**：
- 对浏览器 API 的异常行为缺乏防御意识
- 没有对不可信输入进行 try-catch 包裹

**防护措施**：
```typescript
// ✅ 正确：try-catch 包裹不可信输入处理
function decodeJwtPayload(token: string): Record<string, unknown> | null {
  try {
    const payload = token.split('.')[1]
    if (!payload) return null
    const decoded = atob(payload)
    return JSON.parse(decoded)
  } catch {
    console.warn('JWT 解码失败，token 格式错误')
    return null
  }
}
```

### 2.7 构建配置不当（BUG-13）

**根因**：Vite `manualChunks` 使用对象形式时，某些模块路径无法正确匹配，导致单文件过大。

**深层原因**：
- 对 Rollup 的 chunk 匹配机制理解不足
- 对象形式的 `manualChunks` 在复杂路径下不可靠

**防护措施**：
```typescript
// ✅ 正确：使用函数形式，精确匹配
manualChunks(id) {
  if (id.includes('echarts') || id.includes('vue-echarts')) return 'echarts'
  if (id.includes('element-plus')) return 'element-plus'
  if (id.includes('node_modules')) return 'vendor'
}
```

---

## 3. 防护机制矩阵

| 防护层 | 工具 | 防护的 Bug | 执行时机 |
|--------|------|-----------|---------|
| **编译期** | TypeScript `strict` + `noImplicitReturns` + `noFallthroughCasesInSwitch` | BUG-1,6,8,14 | `vue-tsc` 构建 |
| **Lint 期** | ESLint `import/first` + `no-use-before-define` + `vue/block-order` | BUG-5 | `pnpm lint` |
| **Pre-commit** | Husky + lint-staged (`--max-warnings=0`) | BUG-5,9 | git commit |
| **CI 脚本** | `check-frontend-bugs.mjs` | BUG-1,2,3,4,6 | `pnpm check:bugs` |
| **测试期** | Vitest 293 项单元测试 | BUG-10,12 | `pnpm test` |
| **E2E 期** | Playwright 10 项端到端测试 | BUG-1,4,7 | `pnpm e2e` |
| **Code Review** | PR 检查清单 | BUG-2,9,10,13 | PR 审查 |

---

## 4. 防御性代码模板

### 4.1 Vue SFC 标准模板（防护 BUG-3,4,5,9）

```vue
<script setup lang="ts">
// ✅ 1. import 语句始终在最顶部
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import DOMPurify from 'dompurify'
import { sanitizeHtml } from './renderers/shared'

// ✅ 2. 组合式函数调用
const { t } = useI18n()

// ✅ 3. Props 定义（带类型）
interface Props {
  data: Record<string, unknown>
  type?: string
}
const props = defineProps<Props>()

// ✅ 4. 计算属性（使用 Number() 包装数值）
const styles = computed(() => ({
  borderRadius: `${Number(props.data.borderRadius) || 0}px`,
  height: `${Number(props.data.height) || 100}px`,
}))

// ✅ 5. v-html 始终使用 sanitizeHtml
const sanitizedContent = computed(() => 
  sanitizeHtml(String(props.data.content || ''))
)
</script>

<template>
  <!-- ✅ 所有中文文本使用 t() 函数 -->
  <div :style="styles" v-html="sanitizedContent" />
  <span>{{ t('倒计时') }}: {{ countdownDisplay }}</span>
</template>

<style scoped>
/* ✅ CSS 占位符使用 data 属性 + attr()，不使用 t() */
.rte-content:empty::before {
  content: attr(data-placeholder);
}
</style>
```

### 4.2 PropType 定义模板（防护 BUG-1,11）

```typescript
// types.ts
export type PropType =
  | 'input'
  | 'textarea'
  | 'color-picker'
  | 'switch'
  | 'select'
  | 'datetime-picker'
  | 'image-upload'

export interface PropDefine {
  key: string
  label: string
  type: PropType
  default?: unknown
  options?: { label: string; value: string | number }[]
}
```

### 4.3 安全存储模板（防护 BUG-10）

```typescript
// ✅ 敏感信息存储至 sessionStorage + Base64
const STORAGE_KEY = 'auth_data'

export function saveAuthData(token: string, userId: string, role: string) {
  const payload = JSON.stringify({ token, userId, role })
  sessionStorage.setItem(STORAGE_KEY, btoa(payload))
}

export function loadAuthData() {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    if (!raw) return null
    return JSON.parse(atob(raw))
  } catch {
    console.warn('Auth 数据解码失败')
    return null
  }
}

export function clearAuthData() {
  sessionStorage.removeItem(STORAGE_KEY)
}
```

### 4.4 异常处理模板（防护 BUG-8）

```typescript
// ✅ 对不可信外部输入始终使用 try-catch
export function safeDecode<T>(input: string, fallback: T): T {
  try {
    return JSON.parse(atob(input)) as T
  } catch {
    console.warn('解码失败，使用 fallback 值')
    return fallback
  }
}

// ✅ Token 解码专用
export function decodeTokenPayload(token: string): Record<string, unknown> | null {
  try {
    const payload = token.split('.')[1]
    if (!payload) return null
    return JSON.parse(atob(payload))
  } catch {
    console.warn('Token 格式错误，无法解码')
    return null
  }
}
```

---

## 5. CI 门禁脚本

### 5.1 使用方式

在 `package.json` 的 `scripts` 中添加：

```json
{
  "scripts": {
    "check:bugs": "node scripts/check-frontend-bugs.mjs"
  }
}
```

### 5.2 执行时机

| 时机 | 命令 | 说明 |
|------|------|------|
| 本地开发 | `pnpm check:bugs` | 手动执行 |
| Pre-commit | Husky hook 中追加 | 提交前检查 |
| CI/CD | GitHub Actions | PR 合并前检查 |

### 5.3 脚本检测能力

| 检测项 | Bug | 报告方式 |
|--------|-----|---------|
| PropsPanel 覆盖 PropType | BUG-1 | error |
| PropsPanel 未定义的 PropType | BUG-11 | error |
| v-html 未经净化 | BUG-2 | error |
| 直接调用 DOMPurify.sanitize | BUG-9 | error |
| CSS 中误用 t() | BUG-3 | error |
| 硬编码中文文本 | BUG-4 | warning |
| 缺少 Number() 转换 | BUG-6 | warning |

---

## 6. Code Review 检查清单

### 6.1 类型安全

- [ ] 新增 `PropType` 时，`PropsPanel.vue` 是否有对应渲染分支
- [ ] `Record<string, unknown>` 类型的值在用于 CSS 计算时是否有 `Number()` 包装
- [ ] `atob()`/`JSON.parse()` 是否包裹在 try-catch 中
- [ ] `switch` 语句是否使用了 exhaustive check（`never` 类型守护）

### 6.2 安全

- [ ] `v-html` 绑定的内容是否经过 `sanitizeHtml()` 净化
- [ ] 是否直接调用了 `DOMPurify.sanitize`（应使用统一函数）
- [ ] 敏感信息（Token/ID/Role）是否存储在 `sessionStorage`（非 `localStorage`）
- [ ] 敏感信息是否经过 Base64 编码

### 6.3 i18n

- [ ] 模板中所有中文文本是否使用 `t()` 函数
- [ ] CSS `content` 属性是否使用 `data-placeholder` + `attr()` 方案
- [ ] JS 运行时中文（如倒计时显示）是否使用 `t()` 函数

### 6.4 代码组织

- [ ] `import` 语句是否在 `<script setup>` 最顶部
- [ ] 是否有变量在 import 之前使用
- [ ] SFC 块顺序是否为 script → template → style

### 6.5 构建配置

- [ ] `manualChunks` 是否使用函数形式（非对象形式）
- [ ] 新增依赖是否需要更新 chunk 分割逻辑

---

## 附录：根因分类统计

| 根因类别 | Bug 数量 | 占比 | 防护级别 |
|---------|---------|------|---------|
| 类型覆盖不完整 | 2 | 14% | 编译期 + CI |
| 安全标准不统一 | 3 | 21% | ESLint + CI |
| Import 顺序错误 | 1 | 7% | ESLint |
| i18n 遗漏 | 2 | 14% | CI |
| 类型转换遗漏 | 2 | 14% | CI + TS strict |
| 异常处理遗漏 | 1 | 7% | TS strict + 模板 |
| 构建配置不当 | 1 | 7% | Code review |
| 测试不同步 | 1 | 7% | 测试流程 |
| 样式管理分散 | 1 | 7% | 统一模板 |

**结论**：安全类 Bug 占比最高（21%），其次是类型安全类（14%+14%=28%）。防护重点应放在**统一安全函数**和**类型覆盖检测**上。

---

*本文档随项目迭代持续更新。每次修复新 Bug 后，请同步更新对应根因分析和防护措施。*
