/**
 * 分享海报共享绘制原语（方向 A · 2026-10-28）。
 *
 * <p>从 feed/index.vue 帖子海报抽取的纯绘制层：常量 / 文本换行 / 品牌头 / 二维码矩阵 /
 * 降级文案。本文件**不 import Taro、不 import i18n**——绘制只依赖 ctx 形状，文案由
 * 调用方用各自 t() 传入，这样：
 * <ul>
 *   <li>weapp canvas 2d ctx 与 H5 DOM canvas ctx 共用同一条绘制路径（形状取交集）；</li>
 *   <li>纯函数可在 vitest 里用 ctx mock 单测，不需要 Taro 运行时；</li>
 *   <li>feed 帖子海报与二手商品海报复用同一套版式原语，色值/尺寸只此一处。</li>
 * </ul>
 *
 * <p>可观测行为锁定：feed 的 index.weapp.spec.ts 对画布逻辑尺寸 600×840、dpr 缩放、
 * QR 矩阵逐格 fillRect、降级文案坐标 (44, H-60) 有精确断言——任何修改不得改变
 * 这些坐标与尺寸常量。
 */

/** 海报逻辑画布宽（px，乘以 dpr 后写 canvas.width/height）。 */
export const POSTER_W = 600
/** 海报逻辑画布高。 */
export const POSTER_H = 840
/** 左右安全边距。 */
export const POSTER_MARGIN = 44
/** 品牌色条主色（Threads 黑白口径：海报也走纯黑，不再用旧靛蓝）。 */
export const POSTER_BRAND_COLOR = '#000000'
/** 二维码绘制边长（逻辑 px）。 */
export const POSTER_QR_SIZE = 216
/** 二维码左上角 x。 */
export const POSTER_QR_X = 44
/** 二维码距底偏移：QR 左上角 y = H - 此值。 */
export const POSTER_QR_BOTTOM = 292

/** H-292：二维码左上角 y（feed 既有坐标，weapp 用例锁定）。 */
export function posterQrY(h: number = POSTER_H): number {
  return h - POSTER_QR_BOTTOM
}

/**
 * canvas 2d 绘制上下文形状（H5 DOM ctx 与 weapp canvas 2d ctx 的交集）。
 * 从 DOM 类型取宽容形状，weapp 节点 ctx 结构鸭子匹配。
 */
export type PosterCtx = Pick<
  CanvasRenderingContext2D,
  'fillStyle' | 'font' | 'textAlign' | 'fillRect' | 'fillText' | 'measureText' | 'drawImage' | 'scale'
>

/** 正文自动换行（最多 maxLines 行，末行截断加省略号）。 */
export function wrapPosterBody(ctx: PosterCtx, text: string, maxWidth: number, maxLines: number): string[] {
  const lines: string[] = []
  let line = ''
  let truncated = false
  for (const ch of text) {
    if (lines.length >= maxLines) { truncated = true; break }
    if (ch === '\n') { lines.push(line); line = ''; continue }
    if (ctx.measureText(line + ch).width > maxWidth) {
      lines.push(line)
      line = ch
      if (lines.length >= maxLines) { truncated = true; break }
    } else {
      line += ch
    }
  }
  if (truncated && lines.length === maxLines) lines[maxLines - 1] += '…'
  else if (line) lines.push(line)
  return lines
}

/** 品牌头：白底已由调用方铺好；画 10px 品牌色条 + 左品牌字 + 右副标（居中 y≈76）。 */
export function paintBrandHeader(ctx: PosterCtx, w: number, brandText: string, subText: string): void {
  ctx.fillStyle = POSTER_BRAND_COLOR
  ctx.fillRect(0, 0, w, 10)
  ctx.fillStyle = '#141414'
  ctx.font = '700 30px sans-serif'
  ctx.textAlign = 'left'
  ctx.fillText(brandText, POSTER_MARGIN, 76)
  ctx.fillStyle = '#9aa3b5'
  ctx.font = '400 22px sans-serif'
  ctx.textAlign = 'right'
  ctx.fillText(subText, w - POSTER_MARGIN, 76)
  ctx.textAlign = 'left'
}

/** QR 模块矩阵的最小形状（QRCode.create().modules 的子集；@types 里 get 返回 0/1）。 */
export interface PosterQrMatrix {
  size: number
  get: (row: number, col: number) => number | boolean
}

/**
 * 画二维码模块矩阵（weapp 路径：QRCode.create 纯 JS 无 DOM 依赖）。
 * 先铺 8px 白底衬，再逐格画黑块。坐标与 feed 既有版式一致（用例锁定）。
 */
export function paintQrMatrix(ctx: PosterCtx, qr: PosterQrMatrix, qrSize: number, x: number, y: number): void {
  const cell = qrSize / qr.size
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(x - 8, y - 8, qrSize + 16, qrSize + 16)
  ctx.fillStyle = '#141414'
  for (let row = 0; row < qr.size; row++) {
    for (let col = 0; col < qr.size; col++) {
      if (qr.get(row, col)) ctx.fillRect(x + col * cell, y + row * cell, Math.ceil(cell), Math.ceil(cell))
    }
  }
}

/** 二维码失败降级文案：画在 (44, H-60)（feed 既有坐标，weapp 用例锁定）。 */
export function paintQrFallbackText(ctx: PosterCtx, h: number, text: string): void {
  ctx.fillStyle = '#9aa3b5'
  ctx.font = '400 24px sans-serif'
  ctx.textAlign = 'left'
  ctx.fillText(text, POSTER_MARGIN, h - 60)
}

/** 二维码旁引导文案（右上两行，feed 既有坐标：y = H-200 / H-164）。 */
export function paintQrGuide(ctx: PosterCtx, h: number, title: string, sub: string): void {
  ctx.fillStyle = '#141414'
  ctx.font = '700 26px sans-serif'
  ctx.fillText(title, POSTER_QR_X + POSTER_QR_SIZE + 32, h - 200)
  ctx.fillStyle = '#9aa3b5'
  ctx.font = '400 22px sans-serif'
  ctx.fillText(sub, POSTER_QR_X + POSTER_QR_SIZE + 32, h - 164)
}

/**
 * 金额格式化：long minor 分 → 展示元字符串（整数省略小数）。
 * 与搜索页 goodsPriceOf / 商品详情 priceYuanOf 同算法，海报里不再造第二套。
 */
export function posterPriceYuan(priceMinor: number): string {
  const yuan = Math.floor(priceMinor / 100)
  const cents = priceMinor % 100
  return cents === 0 ? String(yuan) : `${yuan}.${String(cents).padStart(2, '0')}`
}
