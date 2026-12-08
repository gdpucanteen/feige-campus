/**
 * 低代码样式归一化（阶段二）。
 *
 * 把 Page Schema v3 的 LowcodeStyle 归一为 Taro/H5 双端一致的 CSS 内联样式对象：
 *  - 数字一律 rpx（Schema 层约定，见 docs/lowcode-platform-schema-v3.md §2）；
 *  - percent 单位换算为 %；
 *  - `token:xxx` 经主题表解析，解析失败丢弃该属性并产出 issue（失败可见）；
 *  - borderWidth + borderColor 组合为 border 简写（weapp 不支持分写部分边框属性）。
 */
import type { components } from '@api-schema'
import { resolveTokenValue, type LowcodeThemeTokens } from './tokens'

type LowcodeStyle = components['schemas']['LowcodeStyle']

/** 逐边边框键位表：widthKey/colorKey 与 CSS 边名一一对应。 */
const BORDER_SIDES = [
  { widthKey: 'borderTopWidth', colorKey: 'borderTopColor', css: 'top' },
  { widthKey: 'borderRightWidth', colorKey: 'borderRightColor', css: 'right' },
  { widthKey: 'borderBottomWidth', colorKey: 'borderBottomColor', css: 'bottom' },
  { widthKey: 'borderLeftWidth', colorKey: 'borderLeftColor', css: 'left' },
] as const

export interface StyleNormalization {
  style: Record<string, string>
  issues: string[]
}

function lengthToCss(length: { value: number; unit: string }): string {
  if (length.unit === 'percent') return `${length.value}%`
  if (length.unit === 'rpx') return rpxLength(length.value)
  return `${length.value}${length.unit}`
}

/**
 * 动态内联样式不能用裸 rpx：WXSS 认 rpx，H5/WebView 的 style 属性不认。
 * 统一折算成 1rpx = 100vw/750 的 CSS 变量，端上视觉不变，H5 预览才和真机同口径。
 */
export function rpxLength(value: number, followFontScale = false): string {
  // weapp 的 style 认 rpx，保持原生写法；H5/预览才折算 CSS 变量，避免整条声明被判无效。
  if (process.env.TARO_ENV === 'weapp') {
    return followFontScale
      ? `calc(${value}rpx * var(--feige-font-scale, 1))`
      : `${value}rpx`
  }
  return followFontScale
    ? `calc(${value} * var(--feige-rpx) * var(--feige-font-scale, 1))`
    : `calc(${value} * var(--feige-rpx))`
}

function sizeToCss(value: number | string | undefined, theme: LowcodeThemeTokens | undefined, issues: string[], path: string): string | undefined {
  if (value === undefined) return undefined
  if (typeof value === 'number') return rpxLength(value)
  const resolved = resolveTokenValue(value, theme)
  if (resolved.issue !== undefined) {
    issues.push(`${path}: ${resolved.issue}`)
    return undefined
  }
  return resolved.value
}

function colorToCss(value: string | undefined, theme: LowcodeThemeTokens | undefined, issues: string[], path: string): string | undefined {
  if (value === undefined) return undefined
  const resolved = resolveTokenValue(value, theme)
  if (resolved.issue !== undefined) {
    issues.push(`${path}: ${resolved.issue}`)
    return undefined
  }
  return resolved.value
}

export function normalizeLowcodeStyle(style: LowcodeStyle | undefined, theme: LowcodeThemeTokens | undefined): StyleNormalization {
  const result: Record<string, string> = {}
  const issues: string[] = []
  if (style === undefined) return { style: result, issues }

  const width = sizeToCss(style.width, theme, issues, 'style.width')
  if (width !== undefined) result.width = width
  const height = sizeToCss(style.height, theme, issues, 'style.height')
  if (height !== undefined) result.height = height
  // 3.2 自由坐标：left/top 相对最近 absolute 容器左上角；出现即注入绝对定位（数字按 rpx 约定换算）
  const left = sizeToCss(style.left, theme, issues, 'style.left')
  if (left !== undefined) result.left = left
  const top = sizeToCss(style.top, theme, issues, 'style.top')
  if (top !== undefined) result.top = top
  if (left !== undefined || top !== undefined) result.position = 'absolute'
  if (style.padding !== undefined) result.padding = lengthToCss(style.padding)
  if (style.margin !== undefined) result.margin = lengthToCss(style.margin)
  // 2026-10-28 四向独立间距：简写之后逐向写，CSS 级联逐向覆盖简写（与 Web 语义一致）。
  // 「距前一行间隔」= margin-top、「后面空行」= margin-bottom。
  if (style.marginTop !== undefined) result['margin-top'] = lengthToCss(style.marginTop)
  if (style.marginRight !== undefined) result['margin-right'] = lengthToCss(style.marginRight)
  if (style.marginBottom !== undefined) result['margin-bottom'] = lengthToCss(style.marginBottom)
  if (style.marginLeft !== undefined) result['margin-left'] = lengthToCss(style.marginLeft)
  if (style.paddingTop !== undefined) result['padding-top'] = lengthToCss(style.paddingTop)
  if (style.paddingRight !== undefined) result['padding-right'] = lengthToCss(style.paddingRight)
  if (style.paddingBottom !== undefined) result['padding-bottom'] = lengthToCss(style.paddingBottom)
  if (style.paddingLeft !== undefined) result['padding-left'] = lengthToCss(style.paddingLeft)

  const backgroundColor = colorToCss(style.backgroundColor, theme, issues, 'style.backgroundColor')
  if (backgroundColor !== undefined) result.background = backgroundColor
  const color = colorToCss(style.color, theme, issues, 'style.color')
  if (color !== undefined) result.color = color

  // 字号跟随全局字体缩放：组件内部字号均以 calc(Nrpx * var(--feige-font-scale, 1)) 消费，
  // 节点级 style.fontSize 此前输出裸 rpx——用户把全局字号调到 1.3 时，组件内文字同步放大、
  // 编辑器设的字号纹丝不动，端上出现两种字号混排。这里统一成同一算式，双通道同源。
  if (style.fontSize !== undefined) result['font-size'] = rpxLength(style.fontSize, true)
  if (style.fontWeight !== undefined) result['font-weight'] = style.fontWeight
  if (style.textAlign !== undefined) result['text-align'] = style.textAlign
  // 行高是无单位倍数（非 rpx），与 rich-text/post-card 的 lineHeight prop 同口径；
  // 此前渲染端已读 style.lineHeight 但协议拒收——本轮转正后此处统一消费。
  if (style.lineHeight !== undefined) result['line-height'] = String(style.lineHeight)
  if (style.letterSpacing !== undefined) result['letter-spacing'] = rpxLength(style.letterSpacing)
  if (style.fontFamily !== undefined) result['font-family'] = String(style.fontFamily)

  if (style.borderRadius !== undefined) result['border-radius'] = rpxLength(style.borderRadius)
  // 四角独立圆角：在简写之后逐角写，逐角覆盖简写。
  if (style.borderTopLeftRadius !== undefined) result['border-top-left-radius'] = rpxLength(style.borderTopLeftRadius)
  if (style.borderTopRightRadius !== undefined) result['border-top-right-radius'] = rpxLength(style.borderTopRightRadius)
  if (style.borderBottomLeftRadius !== undefined) result['border-bottom-left-radius'] = rpxLength(style.borderBottomLeftRadius)
  if (style.borderBottomRightRadius !== undefined) result['border-bottom-right-radius'] = rpxLength(style.borderBottomRightRadius)
  const borderStyle = style.borderStyle ?? 'solid'
  if (style.borderWidth !== undefined && style.borderWidth > 0) {
    const borderColor = colorToCss(style.borderColor, theme, issues, 'style.borderColor')
    if (borderColor !== undefined) {
      result.border = `${rpxLength(style.borderWidth)} ${borderStyle} ${borderColor}`
    } else {
      issues.push('style.borderColor: borderWidth 需要配套 borderColor')
    }
  } else if (style.borderColor !== undefined) {
    const borderColor = colorToCss(style.borderColor, theme, issues, 'style.borderColor')
    if (borderColor !== undefined) result['border-color'] = borderColor
  }
  // 逐边边框在简写之后写入，逐向覆盖（只留一条发丝线 = 四边简写 0 + 单边 >0）。
  // 单边 width=0 显式拆掉该边；只给颜色时只改该边颜色。
  for (const side of BORDER_SIDES) {
    const width = style[side.widthKey]
    if (width !== undefined) {
      if (width === 0) {
        result[`border-${side.css}-width`] = '0'
        result[`border-${side.css}-style`] = 'none'
      } else {
        const sideColor = colorToCss(style[side.colorKey] ?? style.borderColor, theme, issues, `style.${side.colorKey}`)
        if (sideColor !== undefined) result[`border-${side.css}`] = `${rpxLength(width)} ${borderStyle} ${sideColor}`
        else issues.push(`style.${side.widthKey}: 需要配套 ${side.colorKey} 或 borderColor`)
      }
    } else if (style[side.colorKey] !== undefined) {
      const sideColor = colorToCss(style[side.colorKey], theme, issues, `style.${side.colorKey}`)
      if (sideColor !== undefined) result[`border-${side.css}-color`] = sideColor
    }
  }
  if (style.boxShadow !== undefined) result['box-shadow'] = style.boxShadow
  if (style.opacity !== undefined) result.opacity = String(style.opacity)
  if (style.overflow !== undefined) result.overflow = style.overflow

  return { style: result, issues }
}
