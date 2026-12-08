/**
 * 客户端错误上报（V120）——小程序端全局错误遥测。
 *
 * 落地链路：
 *  1. JS 错误 / 未处理 Promise 拒绝 → app.ts 在已有的 Taro.onError / onUnhandledRejection /
 *     errorHandler 里调用 {@link reportJsError}（与既有 crash-buffer 崩溃遮罩并存，不替换）。
 *  2. API 请求最终失败（网络中断或 5xx）→ client 的 onRequestError 钩子 → {@link reportApiFailure}。
 *  3. 上报走 {@code POST /api/v2/client/errors}（与业务同一 apiClient，带租户令牌；
 *     skipRetry 避免上报自己退避放大）。用户标识由服务端令牌派生并脱敏，本端不上送 userId。
 *
 * 客户端侧三档自保护（上报通道不能变成新的故障源）：
 *  - 防抖：同页面 + 同错误摘要 30 秒内只发一次；
 *  - 失败缓存：上报失败（弱网/未登录）落本地，最多 20 条，恢复后 {@link flushPendingReports} 重试；
 *  - 静默：任何内部异常都不抛给调用方，绝不影响业务。
 *
 * 可注入依赖是为了单测（storage/网络/时间都可假）；生产默认走 Taro + apiClient。
 */
import Taro from '@tarojs/taro'
import { apiClient, type V2ApiError, type NetworkError } from '../services/api/client'

const PENDING_KEY = 'v2_error_report_pending'
const MAX_PENDING = 20
const DEBOUNCE_MS = 30_000
const STACK_MAX = 2000
const MESSAGE_MAX = 1000
const PAGE_MAX = 255

export type ErrorType = 'JS_ERROR' | 'API_FAILURE' | 'RENDER_ERROR' | 'UNHANDLED_REJECTION'

export interface ErrorReportPayload {
  errorType: ErrorType
  pagePath: string
  errorMessage: string
  stackSummary?: string
  networkStatus: string
  clientTime: number
}

interface Deps {
  upload: (payload: ErrorReportPayload) => Promise<unknown>
  getStorage: (key: string) => unknown
  setStorage: (key: string, value: unknown) => void
  removeStorage: (key: string) => void
  getNetworkType: () => Promise<string>
  now: () => number
}

/** 同页同错 30s 防抖：key = pagePath|errorType|message 摘要 → 最近发送时刻。 */
const debounce = new Map<string, number>()

let deps: Deps = defaultDeps()
let installed = false

function defaultDeps(): Deps {
  return {
    upload: (payload) => apiClient.post('/api/v2/client/errors', payload, { skipRetry: true }),
    getStorage: (key) => Taro.getStorageSync(key),
    setStorage: (key, value) => Taro.setStorageSync(key, value),
    removeStorage: (key) => Taro.removeStorageSync(key),
    getNetworkType: async () => {
      try {
        const res = await Taro.getNetworkType()
        return res.networkType ?? 'unknown'
      } catch {
        return 'unknown'
      }
    },
    now: () => Date.now(),
  }
}

/** 测试注入依赖；生产不调。 */
export function __setErrorReporterDeps(next: Partial<Deps>): void {
  deps = { ...defaultDeps(), ...next }
  debounce.clear()
}

function truncate(value: string | undefined | null, max: number): string | undefined {
  if (!value) return undefined
  const trimmed = value.trim()
  return trimmed.length <= max ? trimmed : trimmed.slice(0, max)
}

function currentPagePath(): string {
  try {
    const pages = Taro.getCurrentPages()
    const route = pages[pages.length - 1]
    return (route?.route ?? 'unknown').slice(0, PAGE_MAX)
  } catch {
    return 'unknown'
  }
}

function errorKey(payload: ErrorReportPayload): string {
  return `${payload.pagePath}|${payload.errorType}|${payload.errorMessage.slice(0, 120)}`
}

/** 读本地失败队列（最多 MAX_PENDING）。 */
export function pendingReports(): ErrorReportPayload[] {
  try {
    const raw = deps.getStorage(PENDING_KEY)
    if (!Array.isArray(raw)) return []
    return raw.filter((item): item is ErrorReportPayload =>
      item && typeof item === 'object' && typeof (item as ErrorReportPayload).errorMessage === 'string')
  } catch {
    return []
  }
}

function savePending(list: ErrorReportPayload[]): void {
  try {
    deps.setStorage(PENDING_KEY, list.slice(-MAX_PENDING))
  } catch {
    // 存储写失败不阻塞上报主流程
  }
}

function queueForRetry(payload: ErrorReportPayload): void {
  const next = [...pendingReports(), payload].slice(-MAX_PENDING)
  savePending(next)
}

/**
 * 发送一条上报。防抖 + 失败入队。永不抛错。
 */
export async function dispatch(payload: ErrorReportPayload): Promise<void> {
  try {
    const key = errorKey(payload)
    const last = debounce.get(key) ?? 0
    if (deps.now() - last < DEBOUNCE_MS) return
    debounce.set(key, deps.now())
    await deps.upload(payload)
    // 成功后顺手把本地积压重发一轮（弱网恢复后追平）。
    void flushPendingReports()
  } catch {
    queueForRetry(payload)
  }
}

/** 重发本地失败队列；逐条发，成功的出队。永不抛错。 */
export async function flushPendingReports(): Promise<void> {
  const pending = pendingReports()
  if (pending.length === 0) return
  const survivors: ErrorReportPayload[] = []
  for (const item of pending) {
    try {
      await deps.upload(item)
    } catch {
      survivors.push(item)
    }
  }
  savePending(survivors)
}

/** JS 错误入口（由 app.ts 的 Taro.onError / errorHandler 调用）。 */
export function reportJsError(message: string, stack?: string, type: ErrorType = 'JS_ERROR'): void {
  void buildAndDispatch(type, message, stack)
}

/** 未处理 Promise 拒绝入口。 */
export function reportUnhandledRejection(reason: unknown): void {
  const message = reason instanceof Error ? `${reason.name}: ${reason.message}` : String(reason ?? 'Unknown rejection')
  void buildAndDispatch('UNHANDLED_REJECTION', message, reason instanceof Error ? reason.stack : undefined)
}

/** API 失败入口（client onRequestError 钩子）。 */
export function reportApiFailure(error: V2ApiError | NetworkError, requestPath: string): void {
  const message = `${error.name} ${requestPath}${'httpStatus' in error ? ` (HTTP ${error.httpStatus})` : ''}: ${error.message}`
  void buildAndDispatch('API_FAILURE', message, undefined)
}

/**
 * 低代码渲染异常入口。
 *
 * 复用 V120 的 RENDER_ERROR 通道，把 pageKey/releaseId 放进 message，
 * 这样聚合时能区分“哪一版页面在哪个页面键上报错”，而不是只有一句组件错误。
 */
export function reportRenderError(
  pageKey: string,
  releaseId: string | null | undefined,
  issue: { kind: string; message: string },
): void {
  const release = releaseId && releaseId.length > 0 ? releaseId : 'no-release'
  void buildAndDispatch('RENDER_ERROR', `[lowcode:${pageKey}@${release}] [${issue.kind}] ${issue.message}`)
}

async function buildAndDispatch(type: ErrorType, message: string, stack?: string): Promise<void> {
  const trimmedMessage = truncate(message, MESSAGE_MAX)
  if (!trimmedMessage) return
  let networkStatus = 'unknown'
  try {
    networkStatus = await deps.getNetworkType()
  } catch {
    // 保留 unknown
  }
  const payload: ErrorReportPayload = {
    errorType: type,
    pagePath: currentPagePath(),
    errorMessage: trimmedMessage,
    stackSummary: truncate(stack, STACK_MAX),
    networkStatus,
    clientTime: deps.now(),
  }
  await dispatch(payload)
}

/**
 * 在应用启动处安装：订阅 apiClient 的失败钩子，并在 App onShow 时追发本地积压。
 * 幂等（重复安装只绑一次）。Taro.onError / onUnhandledRejection 仍由 app.ts 注册
 * （那里已有 crash-buffer 遮罩逻辑），本函数不重复注册以免互相覆盖。
 */
export function installErrorReporter(): void {
  if (installed) return
  installed = true
  try {
    apiClient.onRequestError((error, context) => {
      reportApiFailure(error, context.requestPath)
    })
    Taro.onAppShow?.(() => {
      void flushPendingReports()
    })
  } catch {
    // 安装失败不阻塞启动
  }
}

export { MESSAGE_MAX, STACK_MAX, MAX_PENDING, DEBOUNCE_MS }
