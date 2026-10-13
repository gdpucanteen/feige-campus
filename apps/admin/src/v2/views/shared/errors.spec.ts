/**
 * 错误呈现的钉子：分支只认契约码，文案缺失时退到本地方，绝不因为 message 变了就换行为。
 */
import { describe, expect, it } from 'vitest'
import { NetworkError, V2ApiError } from '../../api/client'
import { describeActionFailure, describeFailure, describeLoadFailure, kindOfCode, presentError } from './errors'

function envelope(
  code: string,
  message = '',
  overrides: Partial<{ httpStatus: number; retryable: boolean; traceId: string; retryAfterSeconds: number | null }> = {},
): V2ApiError {
  return new V2ApiError({
    code,
    number: 10_000,
    httpStatus: overrides.httpStatus ?? 409,
    message,
    traceId: overrides.traceId ?? 'tr-1',
    retryable: overrides.retryable ?? false,
    details: {},
    envelope: true,
    retryAfterSeconds: overrides.retryAfterSeconds ?? null,
  })
}

describe('presentError：按码分支', () => {
  it.each([
    ['CAPABILITY_NOT_CONFIGURED', 'capability'],
    ['ADMIN_ACTION_REQUIRES_APPROVAL', 'approval'],
    ['OPTIMISTIC_LOCK_CONFLICT', 'conflict'],
    ['IDEMPOTENT_KEY_REUSED', 'conflict'],
    ['AUTH_TOKEN_EXPIRED', 'auth'],
    ['ACCESS_DENIED', 'auth'],
    ['VALIDATION_FAILED', 'validation'],
    ['WRITE_FROZEN', 'frozen'],
    ['CLIENT_UPGRADE_REQUIRED', 'upgrade'],
    ['RESOURCE_NOT_FOUND', 'notFound'],
    ['RATE_LIMITED', 'unavailable'],
    ['LEDGER_IMBALANCE', 'unknown'],
  ] as const)('%s → %s', (code, kind) => {
    expect(kindOfCode(code)).toBe(kind)
    expect(presentError(envelope(code)).kind).toBe(kind)
  })

  it('message 只是展示，不参与判定：同一码换文案行为不变', () => {
    const bare = presentError(envelope('CAPABILITY_NOT_CONFIGURED', ''))
    const verbose = presentError(envelope('CAPABILITY_NOT_CONFIGURED', '跑腿没有独立放款入口'))
    expect(bare.kind).toBe(verbose.kind)
    expect(bare.text).toBe('服务端该能力未装配（CAPABILITY_NOT_CONFIGURED），本操作暂不可用')
    expect(verbose.text).toBe('跑腿没有独立放款入口')
  })

  it('网络层失败归入 unavailable 且可重试，与契约错误信封区分开', () => {
    const presented = presentError(new NetworkError('fetch 超时'))
    expect(presented.code).toBe('NETWORK_ERROR')
    expect(presented.kind).toBe('unavailable')
    expect(presented.retryable).toBe(true)
    expect(presented.text).toContain('fetch 超时')
  })

  it('非 Error 抛出不能把页面打崩', () => {
    expect(presentError('boom').kind).toBe('unknown')
    expect(presentError(undefined).text).toBe('请求失败，请稍后重试')
  })

  it('Retry-After 建议等待秒数原样透出到 PresentedError', () => {
    expect(presentError(envelope('RATE_LIMITED', '', { retryAfterSeconds: 30 })).retryAfterSeconds).toBe(30)
    expect(presentError(envelope('MAINTENANCE_MODE', '', { retryAfterSeconds: null })).retryAfterSeconds).toBeNull()
  })
})

describe('面向管理员的一句话', () => {
  it('读取失败带码与 trace，便于对日志', () => {
    expect(describeLoadFailure(envelope('RESOURCE_NOT_FOUND', '订单不存在', { traceId: 'tr-9' })))
      .toBe('订单不存在（RESOURCE_NOT_FOUND · trace tr-9）')
  })

  it('缺审批单时明确「本次未执行」，不让管理员以为已提交', () => {
    expect(describeActionFailure(envelope('ADMIN_ACTION_REQUIRES_APPROVAL', '需要 approvalId')))
      .toBe('强制动作需要审批单：请在弹窗内填写 approvalId 后重新提交（本次未执行）')
  })

  it('并发冲突只给「该怎么做」，不替调用方断言「列表已刷新」（P1-5）', () => {
    // 这条断言原先写的是 toContain('列表已刷新') —— 把谎话固化成了断言。
    // 这个 helper 不知道调用方有没有重拉列表，所以它**不许**作事实性陈述；
    // "已刷新"只能由真正 await reload() 过的页面自己说。
    const text = describeActionFailure(envelope('OPTIMISTIC_LOCK_CONFLICT', '版本不一致'))
    expect(text).toContain('版本不一致')
    expect(text).toContain('不要用同一份数据重试')
    expect(text).not.toContain('列表已刷新')
  })

  // 2026-09-21 复查补的：认证审核页那条"非版本冲突"的失败分支并没有刷新列表，
  // 用它就会对着管理员说一句没做过的事 ⇒ 中性呈现必须是独立的一条。
  it('describeFailure 只给消息+码+trace，不承诺任何后续动作', () => {
    const text = describeFailure(envelope('STUDENT_VERIFICATION_REJECTED', '该认证已驳回', { traceId: 'tr-9' }))
    expect(text).toBe('该认证已驳回（STUDENT_VERIFICATION_REJECTED · trace tr-9）')
    expect(text).not.toContain('列表已刷新')
    expect(text).not.toContain('重新登录')
  })

  it('动作失败落到未知码时也用中性呈现（不硬编行为承诺）', () => {
    expect(describeActionFailure(envelope('STUDENT_VERIFICATION_REJECTED', '不能重复驳回', { traceId: 'tr-9' })))
      .toBe('不能重复驳回（STUDENT_VERIFICATION_REJECTED · trace tr-9）')
  })

  // Retry-After 是服务端 429/503 明确给的重试时机，照实透出；没给就不编造建议。
  it('服务端给了 Retry-After 时缀上建议等待秒数，没给保持既有文案', () => {
    const withAdvice = describeActionFailure(envelope('RATE_LIMITED', '请求过于频繁', { retryAfterSeconds: 30 }))
    expect(withAdvice).toContain('请求过于频繁')
    expect(withAdvice).toContain('（建议 30 秒后重试）')

    const withoutAdvice = describeActionFailure(envelope('RATE_LIMITED', '请求过于频繁'))
    expect(withoutAdvice).not.toContain('建议')
  })
})
