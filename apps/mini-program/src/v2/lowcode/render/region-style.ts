/**
 * 区域布局样式（阶段六）：stack/row/grid 映射为 flex（weapp 不依赖 CSS grid）。
 * gap 为 LengthValue；grid 以 flex-wrap 近似（子项等宽分栏属组件级能力，登记为 3.1 边界）。
 */
import { rpxLength } from './normalize-style'

type RegionLayout = { type?: string; gap?: { value: number; unit: string }; columns?: number } | undefined

function gapToCss(gap: RegionLayout): string {
  const gapValue = gap?.gap
  if (!gapValue) return '0'
  if (gapValue.unit === 'percent') return `${gapValue.value}%`
  if (gapValue.unit === 'rpx') return rpxLength(gapValue.value)
  return `${gapValue.value}${gapValue.unit}`
}

export function regionStyle(layout: RegionLayout): Record<string, string> {
  const gap = gapToCss(layout)
  if (layout?.type === 'row') {
    return { display: 'flex', 'flex-direction': 'row', 'flex-wrap': 'wrap', gap, 'align-items': 'center' }
  }
  if (layout?.type === 'grid') {
    return { display: 'flex', 'flex-direction': 'row', 'flex-wrap': 'wrap', gap }
  }
  return { display: 'flex', 'flex-direction': 'column', gap }
}
