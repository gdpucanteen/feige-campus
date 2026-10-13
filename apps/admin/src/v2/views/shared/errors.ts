/**
 * V2 管理端错误呈现：只按 `code` 分支，绝不按 `message` 判断。
 *
 * 契约在 `Error` 描述里写死了这条口径（"message 允许随文案调整，不得用于分支判断"），
 * 所以本页族把所有分支放在这里：UI 需要区分的是"能力没装配 / 缺审批单 / 版本冲突 /
 * 令牌失效"这四类，而不是服务端今天这句中文怎么写。
 */
import { NetworkError, V2ApiError } from '../../api/client'

export type ErrorKind =
  | 'capability'
  | 'approval'
  | 'conflict'
  | 'auth'
  | 'validation'
  | 'frozen'
  | 'upgrade'
  | 'notFound'
  | 'unavailable'
  | 'unknown'

export interface PresentedError {
  /** 契约 ErrorCode 原值；网络层失败时为 `NETWORK_ERROR`（不是契约码，仅用于展示）。 */
  code: string
  kind: ErrorKind
  /** 面向管理员的一句话：优先服务端 message，缺失时退到本表文案。 */
  text: string
  retryable: boolean
  traceId: string
  /** 429/503 响应头 Retry-After 的建议等待秒数；null 表示服务端没给建议。 */
  retryAfterSeconds: number | null
}

/** 需要改变 UI 行为（禁用控件、要求补字段）的码，逐一映射到 kind。 */
const CODE_KIND: Record<string, ErrorKind> = {
  CAPABILITY_NOT_CONFIGURED: 'capability',
  ADMIN_ACTION_REQUIRES_APPROVAL: 'approval',
  OPTIMISTIC_LOCK_CONFLICT: 'conflict',
  IDEMPOTENT_KEY_REUSED: 'conflict',
  IDEMPOTENT_REPLAY: 'conflict',
  CONFLICT: 'conflict',
  AUTH_INVALID_CREDENTIALS: 'auth',
  AUTH_TOKEN_EXPIRED: 'auth',
  AUTH_TOKEN_REVOKED: 'auth',
  AUTH_REFRESH_REPLAY: 'auth',
  AUTH_MFA_REQUIRED: 'auth',
  AUTH_MFA_INVALID: 'auth',
  TENANT_CONTEXT_MISSING: 'auth',
  ACCESS_DENIED: 'auth',
  ACCOUNT_DISABLED: 'auth',
  VALIDATION_FAILED: 'validation',
  WRITE_FROZEN: 'frozen',
  CLIENT_UPGRADE_REQUIRED: 'upgrade',
  RESOURCE_NOT_FOUND: 'notFound',
  MAINTENANCE_MODE: 'unavailable',
  RATE_LIMITED: 'unavailable',
}

/** 服务端 message 为空（或不是信封）时的兜底文案。 */
const KIND_TEXT: Record<ErrorKind, string> = {
  capability: '服务端该能力未装配（CAPABILITY_NOT_CONFIGURED），本操作暂不可用',
  approval: '该动作需要二次确认审批单（ADMIN_ACTION_REQUIRES_APPROVAL）',
  conflict: '并发冲突：记录已被他人改动，请基于最新状态重试',
  auth: '会话无效或已失效，请重新登录 V2 会话',
  validation: '请求不满足契约约束，请检查表单',
  frozen: '切换窗口内写入被冻结（WRITE_FROZEN），稍后自动恢复',
  upgrade: '客户端版本过低，需要升级后才能调用该接口',
  notFound: '目标记录不存在，或不在当前学校的可见范围内',
  unavailable: '服务暂不可用（维护中或限流），请稍后重试',
  unknown: '请求失败，请稍后重试',
}

export function kindOfCode(code: string): ErrorKind {
  return CODE_KIND[code] ?? 'unknown'
}

/** 只有契约码才算"服务端明确说了"；本表用于"页面在发请求前就知道会失败"的场景。 */
export function fallbackText(kind: ErrorKind): string {
  return KIND_TEXT[kind]
}

export function presentError(cause: unknown): PresentedError {
  if (cause instanceof V2ApiError) {
    const kind = kindOfCode(cause.code)
    return {
      code: cause.code,
      kind,
      text: cause.message.trim() === '' ? KIND_TEXT[kind] : cause.message,
      retryable: cause.retryable,
      traceId: cause.traceId,
      retryAfterSeconds: cause.retryAfterSeconds,
    }
  }
  if (cause instanceof NetworkError) {
    return {
      code: 'NETWORK_ERROR',
      kind: 'unavailable',
      text: `网络不可达：${cause.message}`,
      retryable: true,
      traceId: '',
      retryAfterSeconds: null,
    }
  }
  const message = cause instanceof Error ? cause.message : ''
  return {
    code: 'UNKNOWN',
    kind: 'unknown',
    text: message.trim() === '' ? KIND_TEXT.unknown : message,
    retryable: false,
    traceId: '',
    retryAfterSeconds: null,
  }
}

/**
 * 中性呈现：只给"服务端消息（契约码 · trace）"，不承诺任何后续动作。
 * 页面在"这次失败不代表记录状态已刷新"的情况下必须用这一条，
 * 否则会对着管理员说一句没做过的事（`describeActionFailure` 曾无条件说"列表已刷新"，见下）。
 */
export function describeFailure(cause: unknown): string {
  const error = presentError(cause)
  return error.traceId === '' ? error.text : `${error.text}（${error.code} · trace ${error.traceId}）`
}

/** 列表/详情读取失败时的一行提示（带 traceId 便于对日志）。 */
export function describeLoadFailure(cause: unknown): string {
  return describeFailure(cause)
}

/**
 * 危险动作失败时的提示：乐观锁冲突与幂等键复用必须说清"该怎么做"，
 * 否则管理员会连着点，把 409 当成网络抖动。
 *
 * <p><b>但绝不替调用方断言"已经做了什么"（P1-5）</b>：这个 helper 不知道调用方有没有重拉列表，
 * 原先冲突分支无条件拼一句"（列表已刷新…）"，在"只弹提示不重拉"的调用点（如
 * `orders/index.vue`）就是对管理员说谎——他以为看到的是最新数据，对着旧行再次提交继续 409。
 * 因此这里只保留**建议**（"请基于最新状态重新操作，不要重试同一份数据"），
 * **事实性断言由真正重拉过的页面自己说出来**（sla-tasks / risk-appeals / withdrawals /
 * verification-review / orders 五页在 409 分支先 `await reload()` 再提示）。
 */
export function describeActionFailure(cause: unknown): string {
  const error = presentError(cause)
  let text: string
  if (error.kind === 'capability') {
    text = `该操作服务端未装配：${error.text}`
  } else if (error.kind === 'approval') {
    text = '强制动作需要审批单：请在弹窗内填写 approvalId 后重新提交（本次未执行）'
  } else if (error.kind === 'conflict') {
    // 只给建议，不作"已刷新"的事实陈述（见上）。
    text = `并发/幂等冲突：${error.text}（请基于最新状态重新操作，不要用同一份数据重试）`
  } else if (error.kind === 'auth') {
    text = `会话或权限问题：${error.text}`
  } else {
    text = describeFailure(cause)
  }
  // 服务端明确给了 Retry-After 就照实透出（限流/维护窗口），别让管理员瞎猜重试时机
  if (error.retryAfterSeconds !== null) {
    return `${text}（建议 ${error.retryAfterSeconds} 秒后重试）`
  }
  return text
}
