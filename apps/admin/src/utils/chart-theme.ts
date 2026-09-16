/**
 * Apple 风格 ECharts 主题工具
 * 统一 tooltip / 坐标轴 / 渐变面积填充的视觉语言
 * 与 src/styles/index.css 中的设计 Token 保持一致
 */

/** Apple 风格 tooltip（毛玻璃圆角卡片） */
export const appleTooltip = {
  backgroundColor: 'rgba(255, 255, 255, 0.92)',
  borderColor: 'rgba(0, 0, 0, 0.06)',
  borderWidth: 1,
  padding: [12, 16],
  textStyle: { color: '#1d2939', fontSize: 13 },
  extraCssText: 'border-radius: 10px; box-shadow: 0 8px 24px -4px rgba(16,24,40,0.12); backdrop-filter: blur(12px);',
} as const

/** Apple 风格图例 */
export const appleLegend = {
  textStyle: { color: '#98a2b3', fontSize: 13 },
  icon: 'roundRect',
  itemWidth: 12,
  itemHeight: 4,
  itemGap: 24,
} as const

/** Apple 风格类目轴 (xAxis) */
export const appleCategoryAxis = (data: unknown[]) => ({
  type: 'category',
  data,
  axisLine: { lineStyle: { color: 'rgba(16,24,40,0.06)' } },
  axisLabel: { color: '#98a2b3', fontSize: 12 },
  axisTick: { show: false },
})

/** Apple 风格数值轴 (yAxis) */
export const appleValueAxis = {
  type: 'value',
  splitLine: { lineStyle: { color: 'rgba(16,24,40,0.04)', type: 'dashed' } },
  axisLabel: { color: '#98a2b3', fontSize: 12 },
  axisLine: { show: false },
  axisTick: { show: false },
} as const

/**
 * 纵向渐变面积填充（顶部 20% 不透明度 → 底部透明）
 * @param rgb "79, 70, 229" 格式的 RGB 通道串
 */
export const appleAreaGradient = (rgb: string) => ({
  type: 'linear' as const,
  x: 0,
  y: 0,
  x2: 0,
  y2: 1,
  colorStops: [
    { offset: 0, color: `rgba(${rgb}, 0.20)` },
    { offset: 1, color: `rgba(${rgb}, 0.01)` },
  ],
})

/** 品牌色 RGB 通道映射（与设计 Token 的色板一致） */
export const chartPalette = {
  primary: '#4f46e5',
  primaryRgb: '79, 70, 229',
  cyan: '#06b6d4',
  cyanRgb: '6, 182, 212',
  green: '#10b981',
  greenRgb: '16, 185, 129',
  amber: '#f59e0b',
  amberRgb: '245, 158, 11',
  red: '#ef4444',
  violet: '#8b5cf6',
  pink: '#ec4899',
  teal: '#14b8a6',
  orange: '#f97316',
} as const

/** Apple 平滑曲线 series 公共项 */
export const appleLine = (name: string, data: number[], color: string, rgb: string) => ({
  name,
  type: 'line' as const,
  smooth: 0.4,
  data,
  lineStyle: { width: 2.5, color },
  areaStyle: appleAreaGradient(rgb),
  itemStyle: { color },
  showSymbol: false,
})
