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

export interface StyleNormalization {
  style: Record<string, string>
  issues: string[]
}

function lengthToCss(length: { value: number; unit: string }): string {
  if (length.unit === 'percent') return `${length.value}%`
  return `${length.value}${length.unit}`
}

function sizeToCss(value: number | string | undefined, theme: LowcodeThemeTokens | undefined, issues: string[], path: string): string | undefined {
  if (value === undefined) return undefined
  if (typeof value === 'number') return `${value}rpx`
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

  const backgroundColor = colorToCss(style.backgroundColor, theme, issues, 'style.backgroundColor')
  if (backgroundColor !== undefined) result.background = backgroundColor
  const color = colorToCss(style.color, theme, issues, 'style.color')
  if (color !== undefined) result.color = color

  // 字号跟随全局字体缩放：组件内部字号均以 calc(Nrpx * var(--feige-font-scale, 1)) 消费，
  // 节点级 style.fontSize 此前输出裸 rpx——用户把全局字号调到 1.3 时，组件内文字同步放大、
  // 编辑器设的字号纹丝不动，端上出现两种字号混排。这里统一成同一算式，双通道同源。
  if (style.fontSize !== undefined) result['font-size'] = `calc(${style.fontSize}rpx * var(--feige-font-scale, 1))`
  if (style.fontWeight !== undefined) result['font-weight'] = style.fontWeight
  if (style.textAlign !== undefined) result['text-align'] = style.textAlign

  if (style.borderRadius !== undefined) result['border-radius'] = `${style.borderRadius}rpx`
  if (style.borderWidth !== undefined && style.borderWidth > 0) {
    const borderColor = colorToCss(style.borderColor, theme, issues, 'style.borderColor')
    if (borderColor !== undefined) {
      result.border = `${style.borderWidth}rpx solid ${borderColor}`
    } else {
      issues.push('style.borderColor: borderWidth 需要配套 borderColor')
    }
  } else if (style.borderColor !== undefined) {
    const borderColor = colorToCss(style.borderColor, theme, issues, 'style.borderColor')
    if (borderColor !== undefined) result['border-color'] = borderColor
  }
  if (style.boxShadow !== undefined) result['box-shadow'] = style.boxShadow
  if (style.opacity !== undefined) result.opacity = String(style.opacity)
  if (style.overflow !== undefined) result.overflow = style.overflow

  return { style: result, issues }
}
