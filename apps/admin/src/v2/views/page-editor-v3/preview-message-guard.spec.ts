import { describe, expect, it } from 'vitest'
import { isTrustedPreviewMessageEvent, resolvePreviewTargetOrigin } from './preview-message-guard'

/**
 * P2-1：编辑器 window 消息接收侧可信校验。
 * 合法来源 = 同源预览窗口（iframe/popup）；跨源/空 origin/错误 source 一律拒绝。
 */
const ORIGIN = 'https://admin.example.com'

function event(overrides: Partial<Pick<MessageEvent, 'origin' | 'source'>> = {}): Pick<MessageEvent, 'origin' | 'source'> {
  return { origin: ORIGIN, source: null, ...overrides }
}

describe('isTrustedPreviewMessageEvent', () => {
  it('同源消息允许（noopener popup 无句柄时仅 origin 校验）', () => {
    expect(isTrustedPreviewMessageEvent(event(), { expectedOrigin: ORIGIN })).toBe(true)
  })

  it('跨源消息拒绝', () => {
    expect(isTrustedPreviewMessageEvent(event({ origin: 'https://evil.example' }), { expectedOrigin: ORIGIN })).toBe(false)
    expect(isTrustedPreviewMessageEvent(event({ origin: '' }), { expectedOrigin: ORIGIN })).toBe(false)
  })

  it('expectedOrigin 为空串时拒绝一切（禁止"未配置即放行"）', () => {
    expect(isTrustedPreviewMessageEvent(event(), { expectedOrigin: '' })).toBe(false)
  })

  it('拿到期望窗口句柄时同时校验 source（错窗口拒绝）', () => {
    const expected = {} as Window
    const other = {} as Window
    expect(isTrustedPreviewMessageEvent(event({ source: expected }), { expectedOrigin: ORIGIN, expectedSource: expected })).toBe(true)
    expect(isTrustedPreviewMessageEvent(event({ source: other }), { expectedOrigin: ORIGIN, expectedSource: expected })).toBe(false)
    expect(isTrustedPreviewMessageEvent(event({ source: null }), { expectedOrigin: ORIGIN, expectedSource: expected })).toBe(false)
  })
})

describe('resolvePreviewTargetOrigin', () => {
  it('显式传入优先，否则回退当前页面 origin（绝不返回 *）', () => {
    expect(resolvePreviewTargetOrigin('https://preview.example')).toBe('https://preview.example')
    const fallback = resolvePreviewTargetOrigin()
    expect(fallback).toBe(window.location.origin)
    expect(fallback).not.toBe('*')
  })
})
