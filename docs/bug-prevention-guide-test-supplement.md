# Bug 根因分析与防护手册 — 测试工程篇

> **版本**：v1.0
> **创建日期**：2026-08-28
> **适用范围**：肥哥校园前端 Admin + Mini-program 项目
> **目的**：对测试编写过程中发现的全部 Bug 进行系统性根因分析，建立防护机制杜绝复发

---

## 目录

1. [Bug 分类总览](#1-bug-分类总览)
2. [根因分析详解](#2-根因分析详解)
3. [测试编写规范](#3-测试编写规范)
4. [CI 门禁规则](#4-ci-门禁规则)
5. [代码审查检查清单](#5-代码审查检查清单)

---

## 1. Bug 分类总览

| 编号 | Bug 描述 | 根因类别 | 严重度 | 防护手段 |
|------|---------|---------|--------|---------|
| TBUG-1 | `vi.mock` 工厂中引用顶层 `const` 变量导致 `ReferenceError` | Vitest mock 提升机制理解不足 | P1 | 强制 `vi.hoisted` 模式 |
| TBUG-2 | 并发 401 队列测试使用 `POST` 方法，触发写请求不重试分支 | HTTP 语义与业务逻辑耦合 | P0 | 测试需匹配源码分支条件 |
| TBUG-3 | `Image` mock 使用 `Object.defineProperty` 在原型上定义 `src`，导致 `this._src` 未初始化 | JS 原型链与闭包交互不当 | P1 | 构造函数内闭包模拟模式 |
| TBUG-4 | `ctx.draw(false, callback)` 的 callback 未被 mock 触发，导致 `canvasToTempFilePath` 永不执行 | 异步回调 mock 遗漏 | P1 | 回调必须同步/显式触发 |
| TBUG-5 | `mockResolvedValueOnce` 时序与 `isRefreshing` 状态不匹配，并发测试间歇性失败 | 异步状态与时序耦合 | P0 | 阻塞式 Promise 控制时序 |
| TBUG-6 | 未附加 `.catch()` 的 Promise 产生 `Unhandled Rejection`，干扰 CI 判定 | Promise 异常处理遗漏 | P1 | 立即附加 catch 或使用 `expect().rejects` |
| TBUG-7 | ESLint 未使用的变量/导入报错（`getRefreshTokenMock`、`ApiError`、`BASE_URL`） | 复制粘贴后未清理 | P2 | ESLint 强制零 error |
| TBUG-8 | `eslint.config.js` 中 `import/first` 规则引用了未安装的 `eslint-plugin-import` | 依赖与配置不同步 | P2 | 修复依赖或移除规则 |
| TBUG-9 | admin 项目间歇性测试失败（`formatScore`、`handleStateChange` 等），单跑通过全跑失败 | 模块级 mock 状态泄漏 | P0 | `beforeEach` 强制 `clearAllMocks` + `resetModules` |
| TBUG-10 | `configValue: ''` / `configValue: null` 测试期望默认场景配置，但实际返回最小配置 | 对源码控制流理解不精确 | P1 | 先读源码再写断言 |

---

## 2. 根因分析详解

### 2.1 Vitest Mock 提升机制理解不足（TBUG-1）

**现象**：测试文件中定义 `const taroMock = { ... }` 然后在 `vi.mock('@tarojs/taro', () => ({ default: taroMock }))` 中引用，运行时报 `ReferenceError: Cannot access 'taroMock' before initialization`。

**根因**：`vi.mock` 调用会被 Vitest **提升到文件顶部**（hoisting），在 `import` 语句之前执行。而 `const taroMock` 是普通的顶层声明，在提升后的 `vi.mock` 执行时尚未初始化。

**防复发措施**：

```typescript
// ✅ 正确：使用 vi.hoisted 将变量声明也提升
const { taroMock, contentApiMock } = vi.hoisted(() => ({
  taroMock: { navigateTo: vi.fn(), showToast: vi.fn() },
  contentApiMock: { like: vi.fn(() => Promise.resolve()) },
}))

vi.mock('@tarojs/taro', () => ({ default: taroMock }))
vi.mock('@/services/api', () => ({ contentApi: contentApiMock }))

// ❌ 错误：const 在 vi.mock 执行时尚未初始化
const taroMock = { navigateTo: vi.fn() }
vi.mock('@tarojs/taro', () => ({ default: taroMock })) // ReferenceError!
```

**规则**：**任何在 `vi.mock` 工厂中引用的变量必须通过 `vi.hoisted` 声明。**

---

### 2.2 HTTP 语义与业务逻辑耦合导致测试方法选择错误（TBUG-2）

**现象**：并发 401 队列测试使用 `method: 'POST'`，期望第二个请求加入刷新队列等待。但源码中 `canRetryOn401(method, url)` 对 POST 请求返回 `false`，导致直接 `logout` 而非排队，测试失败。

**根因**：业务逻辑根据 HTTP 方法做出不同决策（写请求 401 不重试，避免重复创建数据）。测试编写时未充分考虑 HTTP 方法对控制流的影响。

**防复发措施**：

```typescript
// ✅ 正确：测试 401 重试/并发队列逻辑时必须使用 GET 方法
const p1 = request<string>({ url: '/v1/concurrent-401', method: 'GET', skipCache: true })

// ❌ 错误：POST 会触发写请求不重试分支，无法测试并发队列
const p1 = request<string>({ url: '/v1/concurrent-401', method: 'POST', skipCache: true })
```

**规则**：
1. **测试 401 Token 刷新/重试逻辑时，必须使用 `GET` 方法**（读请求允许安全重试）
2. **测试写请求 401 不重试逻辑时，使用 `POST`/`PUT`/`DELETE` 方法**
3. **编写测试前，必须先阅读目标函数的控制流，确认分支条件**

---

### 2.3 JS 原型链与闭包交互不当（TBUG-3）

**现象**：`useImagePreload` 测试中 mock `Image` 构造函数，在原型上用 `Object.defineProperty` 定义 `src` 的 get/set。`set` 中写 `this._src = val`，但 `_src` 从未在实例上初始化，导致 `get` 返回 `undefined`，`setTimeout` 回调中 `this.onload` 也可能未绑定。

**根因**：`Object.defineProperty(MockImage.prototype, 'src', ...)` 在原型上定义了访问器属性。`this._src` 在 `set` 调用前不存在于实例上，JavaScript 会隐式创建它。但在闭包中引用 `_self` 与在原型方法中引用 `this` 产生混淆。

**防复发措施**：

```typescript
// ✅ 正确：构造函数内使用闭包模拟 src 的 get/set
;(global as any).Image = function MockImage() {
  const _self: any = {}
  Object.defineProperty(this, 'src', {
    set(val: string) {
      _self._src = val          // 闭包变量存储
      setTimeout(() => {
        if (this.onload) this.onload()  // this 指向实例
      }, 0)
    },
    get() { return _self._src },
    configurable: true,
  })
}

// ❌ 错误：在原型上 defineProperty，实例未初始化 _src
class MockImage {
  src = ''  // 这里会被原型上的访问器覆盖
  onload: (() => void) | null = null
}
Object.defineProperty(MockImage.prototype, 'src', { ... }) // get 时 _src 不存在
```

**规则**：**mock 浏览器全局构造函数（`Image`、`XMLHttpRequest` 等）时，在构造函数内部使用闭包管理实例状态，不要在原型上定义访问器属性。**

---

### 2.4 异步回调 Mock 遗漏（TBUG-4）

**现象**：`useShareCenter` 的 canvas 裁切测试中，mock `Taro.createCanvasContext` 返回 `{ drawImage: vi.fn(), draw: vi.fn() }`。`draw` 的 mock 不调用其 callback 参数，导致 `Taro.canvasToTempFilePath` 永远不会被执行，Promise 挂起超时。

**根因**：源码中 `ctx.draw(false, () => { Taro.canvasToTempFilePath(...) })` 依赖 `draw` 的回调来触发后续流程。mock 忽略了回调参数。

**防复发措施**：

```typescript
// ✅ 正确：mock 的 draw 同步触发其回调参数
mockCreateCanvasContext.mockReturnValue({
  drawImage: vi.fn(),
  draw: vi.fn((_reserve: boolean, cb: () => void) => { cb() }), // 同步调用回调
})
mockCanvasToTempFilePath.mockImplementation(({ success }) => {
  success({ tempFilePath: '/tmp/cropped.png' })
})

// ❌ 错误：draw 不调用回调，后续 canvasToTempFilePath 永不执行
mockCreateCanvasContext.mockReturnValue({
  drawImage: vi.fn(),
  draw: vi.fn(), // 回调被忽略，Promise 挂起
})
```

**规则**：**mock 任何接受回调参数的异步 API 时，必须在 mock 实现中同步或显式异步调用回调。不能使用 `vi.fn()` 空实现。**

---

### 2.5 异步状态与时序耦合（TBUG-5）

**现象**：并发 401 测试中，第一个请求触发刷新后，使用 `setTimeout(r, 10)` 等待 10ms，期望 `isRefreshing` 已设为 `true`。但 10ms 可能不足以让 Promise 微任务队列排空，导致第二个请求到达时 `isRefreshing` 仍为 `false`，走了不同分支。

**根因**：依赖 `setTimeout` 的固定延时来同步异步状态，不可靠。Promise 微任务的调度时机不确定。

**防复发措施**：

```typescript
// ✅ 正确：使用阻塞式 Promise 精确控制时序
let resolveRefresh!: (val: any) => void
const refreshBlocked = new Promise((r) => { resolveRefresh = r as any })

taroRequestMock.mockResolvedValueOnce(mockResponse(401, {}))
taroRequestMock.mockReturnValueOnce(refreshBlocked.then(() =>
  mockResponse(200, { ... })
))

const p1 = request<string>({ url: '/v1/test', method: 'GET', skipCache: true })
await new Promise((r) => setTimeout(r, 20)) // 等待进入刷新

// 此时 isRefreshing = true，发起第二个请求
const p2 = request<string>({ url: '/v1/test2', method: 'GET', skipCache: true })

// 手动释放刷新，两个请求都完成
resolveRefresh(mockResponse(200, { ... }))

// ❌ 错误：依赖固定延时，时序不可靠
await new Promise((r) => setTimeout(r, 10)) // 可能不够
```

**规则**：
1. **测试异步状态机时，使用阻塞式 Promise 控制时序，不要依赖 `setTimeout` 固定延时**
2. **必须等待足够的时间让微任务队列排空（`await new Promise(r => setTimeout(r, 0))`）**
3. **对时序敏感的测试，必须先让第一个异步操作进入目标状态，再发起第二个操作**

---

### 2.6 Promise 异常处理遗漏（TBUG-6）

**现象**：并发 401 刷新失败测试中，第二个请求 `p2` 从队列收到 `null`，抛出 `ApiError(401)`。但 `p2` 的 Promise rejection 在 `await expect(p2).rejects.toThrow()` 执行前就已经产生，成为 Unhandled Rejection。

**根因**：JavaScript 中，如果 Promise rejection 在 `.catch()` 或 `await` 附加之前就产生了，会触发 `unhandledRejection` 事件。即使后续有 `expect(p2).rejects.toThrow()`，Vitest 仍会报告 unhandled error。

**防复发措施**：

```typescript
// ✅ 正确：立即附加 catch 处理器
const p1 = request({ url: '/v1/fail', method: 'GET', skipCache: true })
const p1Result = p1.then(() => 'ok').catch((e) => e)  // 立即附加

await new Promise((r) => setTimeout(r, 10))

const p2 = request({ url: '/v1/fail2', method: 'GET', skipCache: true })
const p2Result = p2.then(() => 'ok').catch((e) => e)  // 立即附加

const r1 = await p1Result
const r2 = await p2Result
expect(r1).toBeInstanceOf(Error)
expect(r2).toBeInstanceOf(Error)

// ❌ 错误：先发起请求，后续再 await expect，中间窗口产生 unhandled rejection
const p2 = request({ url: '/v1/fail2', method: 'GET', skipCache: true })
await new Promise((r) => setTimeout(r, 10))  // 此时 p2 可能已 reject
await expect(p2).rejects.toThrow()  // 太晚了
```

**规则**：**对预期会 reject 的 Promise，在创建后立即附加 `.catch()` 或 `.then(() => 'ok', (e) => e)`，不要等到后续 `await` 才处理。**

---

### 2.7 ESLint 未使用变量/导入（TBUG-7）

**现象**：测试文件中 import 了 `ApiError`、`BASE_URL` 等，但实际未使用，ESLint 报 `@typescript-eslint/no-unused-vars` error。

**根因**：复制粘贴已有测试模板时，导入了源码中导出的所有符号，但测试中并未使用其中一部分。

**防复发措施**：

```typescript
// ✅ 正确：只导入测试中实际使用的符号
import { request } from './core'

// ❌ 错误：复制粘贴导入但未使用
import { request, ApiError, BASE_URL } from './core'  // ApiError、BASE_URL 未使用
```

**规则**：**测试文件中只导入实际使用的符号。CI 门禁 `eslint --max-warnings=0` 强制零 error。**

---

### 2.8 依赖与配置不同步（TBUG-8）

**现象**：`eslint.config.js` 中配置了 `import/first: 'error'` 规则，但未安装 `eslint-plugin-import` 插件，导致 ESLint 启动即报错。

**根因**：配置文件引用了未安装的依赖，可能是从其他项目复制配置时遗漏了依赖安装。

**防复发措施**：
- `eslint.config.js` 中引用的插件必须在 `package.json` 的 `devDependencies` 中声明
- CI 流程中先 `pnpm install` 再 `pnpm lint`，确保依赖完整

---

### 2.9 模块级 Mock 状态泄漏（TBUG-9）

**现象**：admin 项目中 `formatScore`、`handleStateChange`、`loadData` 等测试在单独运行时通过，全量运行时间歇性失败。

**根因**：`vi.mock` 定义的 mock 函数是模块级单例，跨测试用例共享。如果前一个测试修改了 mock 的返回值（如 `mockResolvedValueOnce`），但未在 `beforeEach` 中重置，后续测试可能消费到残余的 mock 值。

**防复发措施**：

```typescript
// ✅ 正确：beforeEach 中强制清除所有 mock 状态
beforeEach(() => {
  vi.clearAllMocks()      // 清除调用记录和返回值
  vi.resetAllMocks()      // 重置 mock 实现（如果用 mockImplementation）
  // 如有模块级状态，还需 resetModules
  vi.resetModules()
})

// ✅ 正确：对每次测试都需要的 mock 返回值，在 beforeEach 中重新设置
beforeEach(() => {
  vi.clearAllMocks()
  mockRatingApi.objectList.mockResolvedValue({ list: [], total: 0 }) // 每次都设默认值
})
```

**规则**：
1. **每个测试文件的 `beforeEach` 必须调用 `vi.clearAllMocks()`**
2. **对有模块级状态的测试（如 useShareCenter 有 60s 配置缓存），必须使用 `vi.resetModules()` + 动态 `import()` 隔离**
3. **`mockResolvedValueOnce` 消费后立即在 `afterEach` 中 `mockReset` 防止泄漏**

---

### 2.10 对源码控制流理解不精确（TBUG-10）

**现象**：`useShareCenter` 测试中，当 `configValue` 为空字符串或 `null` 时，测试期望返回默认场景配置（`"测试 - 肥哥校园"`），但实际返回最小配置（`"肥哥校园"`）。

**根因**：源码中 `fetchShareConfig` 函数对 `configValue` 的空值有多个分支判断。当 `configValue` 为空字符串时，`configValue.trim()` 为假，跳过 JSON 解析；`typeof configValue === 'object'` 也为假；`raw.titleTemplate` 等也为假。最终 `config` 保持初始值 `{ enabled: true }`，无 `titleTemplate`，`ensureShare` 使用 `'肥哥校园'`。

**防复发措施**：

```typescript
// ✅ 正确：先阅读源码，理解每个分支的出口，再编写精确的断言

// 步骤 1：阅读源码 fetchShareConfig 函数
// - configValue 为有效 JSON 字符串 → JSON.parse
// - configValue 为非 JSON 字符串 → 当作 titleTemplate
// - configValue 为对象 → 直接提取字段
// - configValue 为空/null/undefined 且 raw 有字段 → 用 raw 字段
// - 以上都不匹配 → config 保持 { enabled: true }

// 步骤 2：根据实际控制流编写断言
it('configValue 为空字符串时使用最小配置', async () => {
  mockGetConfig.mockResolvedValue({ configValue: '' })
  const { shareInfo, ensureShare } = useShareCenter('post', { title: '测试' })
  await ensureShare()
  // 实际：config 无 titleTemplate，使用默认 '肥哥校园'
  expect(shareInfo.value.title).toBe('肥哥校园')
})

// ❌ 错误：想当然地期望默认场景配置
it('configValue 为空字符串时使用默认配置', async () => {
  ...
  expect(shareInfo.value.title).toBe('测试 - 肥哥校园')  // 不匹配！
})
```

**规则**：**编写测试断言前，必须先完整阅读目标函数的控制流，理解每个分支的输入输出。不能想当然地猜测行为。**

---

## 3. 测试编写规范

### 3.1 Vitest Mock 规范

| 场景 | 规范 | 级别 |
|------|------|------|
| `vi.mock` 工厂引用变量 | 必须使用 `vi.hoisted` 声明 | **强制** |
| mock 回调参数的 API | 必须在 mock 实现中同步/显式调用回调 | **强制** |
| 模块级状态的测试 | 必须使用 `vi.resetModules()` + 动态 `import()` | **强制** |
| `beforeEach` 清理 | 必须调用 `vi.clearAllMocks()` | **强制** |
| 预期 reject 的 Promise | 创建后立即附加 `.catch()` | **强制** |
| 时序控制 | 使用阻塞式 Promise，不依赖 `setTimeout` 固定延时 | 推荐 |

### 3.2 测试方法选择规范

| 测试场景 | HTTP 方法 | 原因 |
|----------|-----------|------|
| 401 Token 刷新/重试 | `GET` | 写请求 401 不重试 |
| 401 写请求不重试 | `POST`/`PUT`/`DELETE` | 验证不重试逻辑 |
| 请求缓存 | `GET` | 仅 GET 可缓存 |
| 请求去重 | `GET` | 去重仅对 GET 生效 |
| 重试逻辑（5xx） | `GET` | 写请求不重试 |

### 3.3 测试编写流程

```
1. 阅读目标函数源码 → 理解控制流、分支条件、异常处理
2. 列出所有分支 → 为每个分支设计测试用例
3. 确定 mock 策略 → vi.hoisted + vi.mock
4. 编写测试 → 注意方法选择、时序控制、Promise 处理
5. 运行单文件测试 → 确认通过
6. 运行全量测试 → 确认无状态泄漏
7. 运行 ESLint → 确认零 error
8. 运行覆盖率 → 确认目标覆盖率达标
```

---

## 4. CI 门禁规则

### 4.1 测试文件 ESLint 规则

```json
{
  "rules": {
    "@typescript-eslint/no-unused-vars": "error",
    "@typescript-eslint/no-explicit-any": "warn",
    "semi": ["warn", "never"],
    "no-console": "off"
  }
}
```

### 4.2 测试文件命名规范

| 类型 | 命名模式 | 说明 |
|------|---------|------|
| 基础测试 | `xxx.spec.ts` | 覆盖核心路径 |
| 补充测试 | `xxx-supplement.spec.ts` | 覆盖边缘路径 |
| 渲染测试 | `xxx.render.spec.ts` | 组件模板渲染 |

### 4.3 CI 检查命令

```bash
# 1. ESLint（测试文件零 error）
npx eslint apps/*/src --ext .ts,.vue --rule '{"import/first":"off"}' --max-warnings=0

# 2. 全量测试（零失败零错误）
npx vitest run --coverage

# 3. 覆盖率门槛（Stmts >= 90%）
npx vitest run --coverage --coverage.thresholds.stmts=90
```

---

## 5. 代码审查检查清单

### 测试文件审查

- [ ] `vi.mock` 工厂中引用的变量是否通过 `vi.hoisted` 声明？
- [ ] mock 回调参数的 API 是否在 mock 实现中同步调用回调？
- [ ] `beforeEach` 是否调用了 `vi.clearAllMocks()`？
- [ ] 预期 reject 的 Promise 是否立即附加了 `.catch()`？
- [ ] 时序敏感的测试是否使用了阻塞式 Promise 控制？
- [ ] HTTP 方法是否匹配目标分支的条件（GET vs POST）？
- [ ] 模块级状态的测试是否使用了 `vi.resetModules()` 隔离？
- [ ] 是否先阅读源码再编写断言（而非猜测行为）？
- [ ] ESLint 是否零 error？
- [ ] 单文件运行和全量运行是否都通过？
