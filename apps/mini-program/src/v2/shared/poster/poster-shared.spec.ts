/**
 * 海报共享绘制原语用例（方向 A · 2026-10-28）。
 *
 * 不依赖 Taro / DOM：ctx 用 mock 形状，锁定换行截断、QR 矩阵逐格绘制、价格格式化。
 * 坐标常量（QR 位置 / 降级文案坐标）与 feed weapp 用例互为锚点，改动须同步两处。
 */
import { describe, expect, it } from 'vitest'
import {
  POSTER_H,
  POSTER_MARGIN,
  POSTER_QR_SIZE,
  POSTER_W,
  paintBrandHeader,
  paintQrFallbackText,
  paintQrGuide,
  paintQrMatrix,
  posterPriceYuan,
  posterQrY,
  wrapPosterBody,
  type PosterCtx,
} from './poster-shared'

/** 记录 fillRect/fillText 调用的 ctx mock。 */
function makeCtx(): PosterCtx & { fillRectCalls: unknown[][]; fillTextCalls: unknown[][] } {
  const rectCalls: unknown[][] = []
  const textCalls: unknown[][] = []
  const ctx: Record<string, unknown> = {
    fillStyle: '',
    font: '',
    textAlign: 'left',
    fillRect: (...args: unknown[]) => { rectCalls.push(args) },
    fillText: (...args: unknown[]) => { textCalls.push(args) },
    drawImage: () => undefined,
    scale: () => undefined,
    // 模拟窄画布：每个字符按 10px 宽计，便于断言换行
    measureText: (text: string) => ({ width: text.length * 10 }),
    fillRectCalls: rectCalls,
    fillTextCalls: textCalls,
  }
  return ctx as never
}

describe('海报共享原语', () => {
  it('画布常量：600×840 逻辑尺寸（feed weapp 用例同锚点）', () => {
    expect(POSTER_W).toBe(600)
    expect(POSTER_H).toBe(840)
    expect(POSTER_MARGIN).toBe(44)
    expect(POSTER_QR_SIZE).toBe(216)
    expect(posterQrY()).toBe(POSTER_H - 292)
  })

  it('wrapPosterBody：超宽按 measureText 断行，超 maxLines 截断加省略号', () => {
    const ctx = makeCtx()
    // maxWidth=50 → 每行最多 5 个字符（measureText 模拟 10px/字）；16 字 / maxLines=3 → 第 3 行截断加…
    const lines = wrapPosterBody(ctx, '一二三四五六七八九十一二三四五六', 50, 3)
    expect(lines).toEqual(['一二三四五', '六七八九十', '一二三四五…'])
  })

  it('wrapPosterBody：显式换行符断行；不足一行原样返回', () => {
    const ctx = makeCtx()
    expect(wrapPosterBody(ctx, '短文本', 500, 13)).toEqual(['短文本'])
    expect(wrapPosterBody(ctx, '第一行\n第二行', 500, 13)).toEqual(['第一行', '第二行'])
  })

  it('paintQrMatrix：先铺 8px 白底衬，再按矩阵逐格画黑块（2×2 全真 = 4 格）', () => {
    const ctx = makeCtx()
    paintQrMatrix(ctx, { size: 2, get: () => true }, 216, 44, POSTER_H - 292)
    // 白底衬一次
    expect(ctx.fillRectCalls[0]).toEqual([36, POSTER_H - 300, 232, 232])
    // 4 格：cell = 216/2 = 108
    const cells = ctx.fillRectCalls.slice(1)
    expect(cells).toEqual([
      [44, POSTER_H - 292, 108, 108],
      [152, POSTER_H - 292, 108, 108],
      [44, POSTER_H - 184, 108, 108],
      [152, POSTER_H - 184, 108, 108],
    ])
  })

  it('paintQrMatrix：矩阵 false 的格不画', () => {
    const ctx = makeCtx()
    paintQrMatrix(ctx, { size: 2, get: (r, c) => r === 0 && c === 0 }, 216, 44, 548)
    expect(ctx.fillRectCalls.slice(1)).toEqual([[44, 548, 108, 108]])
  })

  it('paintQrFallbackText：降级文案画在 (44, H-60)，与 feed weapp 用例同坐标', () => {
    const ctx = makeCtx()
    paintQrFallbackText(ctx, POSTER_H, '二维码生成失败，可复制链接分享')
    expect(ctx.fillTextCalls[0]).toEqual(['二维码生成失败，可复制链接分享', 44, POSTER_H - 60])
  })

  it('paintBrandHeader：10px 品牌色条 + 左品牌字 (44,76) + 右副标 (W-44,76)，末态 textAlign 复位 left', () => {
    const ctx = makeCtx()
    paintBrandHeader(ctx, POSTER_W, '肥哥校园', '来自 肥哥校园')
    expect(ctx.fillRectCalls[0]).toEqual([0, 0, POSTER_W, 10])
    expect(ctx.fillTextCalls[0]).toEqual(['肥哥校园', 44, 76])
    expect(ctx.fillTextCalls[1]).toEqual(['来自 肥哥校园', POSTER_W - 44, 76])
    expect(ctx.textAlign).toBe('left')
  })

  it('paintQrGuide：标题/副标画在 QR 右侧 (QR_X+QR_SIZE+32, H-200 / H-164)', () => {
    const ctx = makeCtx()
    paintQrGuide(ctx, POSTER_H, '扫码打开这条帖子', '直达帖子内容与评论')
    expect(ctx.fillTextCalls[0]).toEqual(['扫码打开这条帖子', 44 + 216 + 32, POSTER_H - 200])
    expect(ctx.fillTextCalls[1]).toEqual(['直达帖子内容与评论', 44 + 216 + 32, POSTER_H - 164])
  })

  it('posterPriceYuan：分→元，整数省略小数，角分补零', () => {
    expect(posterPriceYuan(12800)).toBe('128')
    expect(posterPriceYuan(2550)).toBe('25.50')
    expect(posterPriceYuan(500)).toBe('5')
    expect(posterPriceYuan(99)).toBe('0.99')
  })
})
