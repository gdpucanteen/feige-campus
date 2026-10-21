import { describe, expect, it } from 'vitest'
import { isTrustedPreviewWindowMessage } from './preview-message-guard'

/**
 * P2-1：H5 预览宿主 window 消息接收侧可信校验。
 * 合法来源 = 同源编辑器宿主（iframe parent / popup opener）；跨源/空 origin/错误 source 拒绝。
 */
const ORIGIN = 'https://h5.example.com'

function event(overrides: Partial<Pick<MessageEvent, 'origin' | 'source'>> = {}): Pick<MessageEvent, 'origin' | 'source'> {
  return { origin: ORIGIN, source: null, ...overrides }
}

describe('isTrustedPreviewWindowMessage', () => {
  it('同源消息允许（无 opener 的同源 iframe 嵌入场景）', () => {
    expect(isTrustedPreviewWindowMessage(event(), { expectedOrigin: ORIGIN })).toBe(true)
  })

  it('跨源消息拒绝（原实现无 opener 时放行任意来源 → P2-1）', () => {
    expect(isTrustedPreviewWindowMessage(event({ origin: 'https://evil.example' }), { expectedOrigin: ORIGIN })).toBe(false)
    expect(isTrustedPreviewWindowMessage(event({ origin: '' }), { expectedOrigin: ORIGIN })).toBe(false)
  })

  it('expectedOrigin 为空串时拒绝一切（禁止"未配置即放行"）', () => {
    expect(isTrustedPreviewWindowMessage(event(), { expectedOrigin: '' })).toBe(false)
  })

  it('opener 可用时同时校验 source（错窗口拒绝）', () => {
    const opener = {} as Window
    const other = {} as Window
    expect(isTrustedPreviewWindowMessage(event({ source: opener }), { expectedOrigin: ORIGIN, expectedSource: opener })).toBe(true)
    expect(isTrustedPreviewWindowMessage(event({ source: other }), { expectedOrigin: ORIGIN, expectedSource: opener })).toBe(false)
  })
})
