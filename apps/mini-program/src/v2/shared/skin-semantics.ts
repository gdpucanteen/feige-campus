/**
 * 状态色（成功 / 警告 / 危险 / 提示）随皮肤走 —— 2026-12-01
 *
 * 背景：皮肤注册表里每套皮肤都写了一份 success/warning/danger/info，但四套浅色皮肤的
 * 语义色几乎逐字相同（#12B76A / #B45309 / #E5484D / #2F80ED），语义"软底"也是统一的
 * #E8F7EE / #FFF3DC / #FFF0F0。于是明亮黄的奶油底上只要出现一个成功/失败提示，就会嵌一块
 * 与页面不同调的白色方块——颜色跟着皮肤变了，状态色没跟。
 *
 * 这里的做法：**皮肤只声明色相意图**（自家 success/warning/danger/info 的基准色），
 * 具体的软底与文字色由本模块按该皮肤的 bg / surface 重新推导：
 *   - 软底 = 皮肤页底 × 语义基准色 12%（浅色）/ 语义基准色 16% 叠加（深色）；
 *   - 文字/图标 = 在基准色上朝"背景的反方向"微调，直到在软底、卡面、页底三处都 ≥ 4.5:1；
 *   - 实底（dangerSolid）= 保证自身与前景 ≥ 4.5:1，前景自动取黑/白。
 *
 * 语义色相本身不跨家族滑动（红仍是红、绿仍是绿）：状态色首先是"能不能看懂"，
 * 其次才是"像不像这套皮肤"。因此跟随的是明度与底色关系，不是色相。
 */

interface Rgba {
  r: number
  g: number
  b: number
  a: number
}

const WHITE: Rgba = { r: 255, g: 255, b: 255, a: 1 }
const BLACK: Rgba = { r: 0, g: 0, b: 0, a: 1 }

function parseColor(value: string): Rgba | null {
  if (value.startsWith('#')) {
    let hex = value.slice(1)
    if (hex.length === 3) hex = hex.split('').map((c) => c + c).join('')
    if (hex.length < 6) return null
    return {
      r: parseInt(hex.slice(0, 2), 16),
      g: parseInt(hex.slice(2, 4), 16),
      b: parseInt(hex.slice(4, 6), 16),
      a: hex.length === 8 ? parseInt(hex.slice(6, 8), 16) / 255 : 1,
    }
  }
  const match = value.match(/rgba?\(([^)]+)\)/)
  if (!match) return null
  const [r, g, b, a] = match[1].split(',').map((part) => parseFloat(part.trim()))
  return { r, g, b, a: a === undefined ? 1 : a }
}

function toHex(color: Rgba): string {
  const part = (n: number) => Math.max(0, Math.min(255, Math.round(n))).toString(16).padStart(2, '0')
  return `#${part(color.r)}${part(color.g)}${part(color.b)}`
}

function composite(fg: Rgba, bg: Rgba): Rgba {
  return {
    r: fg.r * fg.a + bg.r * (1 - fg.a),
    g: fg.g * fg.a + bg.g * (1 - fg.a),
    b: fg.b * fg.a + bg.b * (1 - fg.a),
    a: 1,
  }
}

function luminance(color: Rgba): number {
  const channel = (v: number) => {
    const n = v / 255
    return n <= 0.03928 ? n / 12.92 : Math.pow((n + 0.055) / 1.055, 2.4)
  }
  return 0.2126 * channel(color.r) + 0.7152 * channel(color.g) + 0.0722 * channel(color.b)
}

function ratio(a: Rgba, b: Rgba): number {
  const la = luminance(a)
  const lb = luminance(b)
  return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05)
}

/** 在 base 上叠一层 alpha 的同色（用于"软底"：颜色来自语义基准色，明度来自皮肤）。 */
function tint(base: Rgba, color: Rgba, alpha: number): Rgba {
  return composite({ ...color, a: alpha }, base)
}

/** 线性混合：t=0 取 a，t=1 取 b。 */
function mix(a: Rgba, b: Rgba, t: number): Rgba {
  return {
    r: a.r + (b.r - a.r) * t,
    g: a.g + (b.g - a.g) * t,
    b: a.b + (b.b - a.b) * t,
    a: 1,
  }
}

function solidOf(value: string | undefined): Rgba | null {
  if (!value) return null
  const parsed = parseColor(value)
  if (!parsed) return null
  return parsed.a < 1 ? composite(parsed, WHITE) : parsed
}

/**
 * 把 color 朝黑或白微调，直到对每个背景都 ≥ target。
 *
 * 方向由背景平均亮度决定：浅底把它压深、深底把它提亮——这也正是各皮肤需要的差异：
 * 奶油底上的成功绿要更沉，深色底上的要更亮。
 */
function ensureContrast(color: Rgba, backgrounds: Rgba[], target: number): Rgba {
  const bgLum = backgrounds.reduce((sum, bg) => sum + luminance(bg), 0) / Math.max(1, backgrounds.length)
  const towards = bgLum > 0.42 ? BLACK : WHITE
  // 留 0.05 余量：结果最后要落成 #rrggbb（整数通道），四舍五入可能把 4.50 压成 4.49。
  const goal = target + 0.05
  let current = color
  for (let step = 0; step <= 40; step += 1) {
    if (backgrounds.every((bg) => ratio(current, bg) >= goal)) return current
    current = mix(color, towards, Math.min(1, (step + 1) * 0.025))
  }
  return current
}

/** 在给定底色上选可读的前景（黑白中对比更高的那个）。 */
function readableOn(background: Rgba): string {
  return ratio(WHITE, background) >= ratio(BLACK, background) ? '#FFFFFF' : '#000000'
}

export interface SkinSurfaces {
  /** 页面底色 */
  bg?: string
  /** 卡片面 */
  surface?: string
  /** 次级面 */
  surfaceMuted?: string
}

/** 一套皮肤自报的语义基准色（色相意图），缺项时用通用值兜底。 */
export interface SemanticAnchors {
  success?: string
  warning?: string
  danger?: string
  info?: string
  gold?: string
  unread?: string
}

const FALLBACK_ANCHORS = {
  success: '#12B76A',
  warning: '#B45309',
  danger: '#E5484D',
  info: '#2F80ED',
  gold: '#D97706',
  unread: '#F97316',
}

/**
 * 按皮肤底色推导状态色令牌。
 *
 * 返回的键与 design-tokens.scss 的语义令牌同名（success / successText / successBg /
 * warning / warningBg / danger / dangerText / dangerSolid / dangerBg / info / infoText /
 * infoBg / gold / unread / onDanger），因此页面不需要任何改动。
 */
export function semanticTokensFor(
  surfaces: SkinSurfaces,
  anchors: SemanticAnchors,
  dark: boolean,
): Record<string, string> {
  const pageBg = solidOf(surfaces.bg) ?? (dark ? BLACK : WHITE)
  const surface = solidOf(surfaces.surface) ?? pageBg
  const muted = solidOf(surfaces.surfaceMuted) ?? surface

  const anchor = {
    success: solidOf(anchors.success) ?? solidOf(FALLBACK_ANCHORS.success)!,
    warning: solidOf(anchors.warning) ?? solidOf(FALLBACK_ANCHORS.warning)!,
    danger: solidOf(anchors.danger) ?? solidOf(FALLBACK_ANCHORS.danger)!,
    info: solidOf(anchors.info) ?? solidOf(FALLBACK_ANCHORS.info)!,
    gold: solidOf(anchors.gold) ?? solidOf(FALLBACK_ANCHORS.gold)!,
    unread: solidOf(anchors.unread) ?? solidOf(FALLBACK_ANCHORS.unread)!,
  }

  /**
   * 软底：语义色 14% 叠在"卡面与页底的混合"上。
   *
   * 直接用页底调色会把互补色混成脏灰（薄荷绿 + 琥珀 = 土黄），全用白卡面又等于没跟皮肤；
   * 4:6 的混合既带上皮肤的调子，又保留语义色自己的彩度。
   */
  const softBase = dark ? surface : mix(surface, pageBg, 0.4)
  const soft = (color: Rgba) => tint(softBase, color, dark ? 0.16 : 0.14)

  const textOf = (color: Rgba, bg: Rgba) => ensureContrast(color, [bg, surface, pageBg, muted], 4.5)

  const successBg = soft(anchor.success)
  const successText = textOf(anchor.success, successBg)
  const warningBg = soft(anchor.warning)
  const warningText = textOf(anchor.warning, warningBg)
  const dangerBg = soft(anchor.danger)
  const dangerText = textOf(anchor.danger, dangerBg)
  const infoBg = soft(anchor.info)
  const infoText = textOf(anchor.info, infoBg)
  const gold = textOf(anchor.gold, pageBg)

  // 实底：白字按钮。压深到与白字 4.5:1 为止（红 #E5484D 直接压白字只有 3.6，必须加深）。
  const dangerSolid = ensureContrast(anchor.danger, [WHITE], 4.5)
  // 图标/纯色块档：不做文字，只需在页底与卡面上都可分（≥3:1）。
  const success = ensureContrast(anchor.success, [pageBg, surface], 3)
  const danger = ensureContrast(anchor.danger, [pageBg, surface], 3)
  const info = ensureContrast(anchor.info, [pageBg, surface], 3)

  return {
    success: toHex(success),
    successText: toHex(successText),
    successBg: toHex(successBg),
    warning: toHex(warningText),
    warningBg: toHex(warningBg),
    danger: toHex(danger),
    dangerText: toHex(dangerText),
    dangerSolid: toHex(dangerSolid),
    dangerBg: toHex(dangerBg),
    info: toHex(info),
    infoText: toHex(infoText),
    infoBg: toHex(infoBg),
    gold: toHex(gold),
    unread: toHex(anchor.unread),
    onDanger: readableOn(dangerSolid),
  }
}
