/**
 * 低代码样式可访问性提示（编辑器侧，不阻断保存/发布）。
 *
 * 只对能拿到 HEX 的“文字色 + 有效底色”做对比度判定。有效底色优先取节点自身
 * backgroundColor，没有则继承最近祖先的 HEX 底色；token:xxx 需要主题表才能解析，
 * 编辑器不猜值，避免把没把握的结论说成校验结果。
 * 字号按 rpx 计：22rpx ≈ 11px，低于此值在手机上已经难读，给运营可见提示。
 */

export const MIN_READABLE_FONT_RPX = 22
export const MIN_CONTRAST_RATIO = 4.5

export interface A11yWarning {
  kind: 'fontSize' | 'contrast'
  size?: number
  ratio?: number
}

interface Rgb {
  r: number
  g: number
  b: number
}

function parseHex(value: unknown): Rgb | null {
  if (typeof value !== 'string') return null
  const match = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i.exec(value.trim())
  if (!match) return null
  let hex = match[1]!
  if (hex.length === 3) hex = hex.split('').map((part) => part + part).join('')
  return {
    r: Number.parseInt(hex.slice(0, 2), 16),
    g: Number.parseInt(hex.slice(2, 4), 16),
    b: Number.parseInt(hex.slice(4, 6), 16),
  }
}

function channelLuminance(channel: number): number {
  const value = channel / 255
  return value <= 0.03928 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4
}

/** WCAG 2.x 相对亮度对比度；入参只接受 HEX，非法值返回 null（不猜 token）。 */
export function contrastRatio(foreground: unknown, background: unknown): number | null {
  const fg = parseHex(foreground)
  const bg = parseHex(background)
  if (!fg || !bg) return null
  const l1 = 0.2126 * channelLuminance(fg.r) + 0.7152 * channelLuminance(fg.g) + 0.0722 * channelLuminance(fg.b)
  const l2 = 0.2126 * channelLuminance(bg.r) + 0.7152 * channelLuminance(bg.g) + 0.0722 * channelLuminance(bg.b)
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05)
}

/** 节点自身写了底色（哪怕是 token/rgba）就不再继承祖先；只有真没写才用 inherited。 */
function effectiveBackground(style: Record<string, unknown> | null | undefined, inherited?: unknown): unknown {
  const own = style?.backgroundColor
  return typeof own === 'string' && own !== '' ? own : inherited
}

export function a11yWarningsForStyle(
  style: Record<string, unknown> | null | undefined,
  inheritedBackground?: unknown,
): A11yWarning[] {
  if (!style) return []
  const out: A11yWarning[] = []
  const fontSize = typeof style.fontSize === 'number' ? style.fontSize : Number(style.fontSize)
  if (Number.isFinite(fontSize) && fontSize > 0 && fontSize < MIN_READABLE_FONT_RPX) {
    out.push({ kind: 'fontSize', size: fontSize })
  }
  const ratio = contrastRatio(style.color, effectiveBackground(style, inheritedBackground))
  if (ratio !== null && ratio < MIN_CONTRAST_RATIO) {
    out.push({ kind: 'contrast', ratio: Math.round(ratio * 100) / 100 })
  }
  return out
}

interface A11yNodeLike {
  style?: Record<string, unknown> | null
  nodes?: readonly A11yNodeLike[] | null
}

interface A11yRegionLike {
  nodes?: readonly A11yNodeLike[] | null
}

interface A11yPageLike {
  regions?: readonly A11yRegionLike[] | null
}

/** 整页汇总（发布确认用）；只收集，不改 schema。 */
export function a11yWarningsInPage(page: A11yPageLike | null | undefined): A11yWarning[] {
  if (!page) return []
  const out: A11yWarning[] = []
  const walk = (nodes: readonly A11yNodeLike[] | null | undefined, inheritedBackground?: unknown): void => {
    for (const node of nodes ?? []) {
      out.push(...a11yWarningsForStyle(node.style, inheritedBackground))
      walk(node.nodes, effectiveBackground(node.style, inheritedBackground))
    }
  }
  for (const region of page.regions ?? []) walk(region.nodes)
  return out
}
