/**
 * 共享样式计算逻辑
 * Admin 和 Mini 端均从此处获取样式计算规则，确保一致性
 */

import type { Platform } from './units'
import { toUnit, toNum } from './units'
import { getProp } from './defaults'
import type { BlockType } from './types'

type Props = Record<string, unknown>

/** CSS 样式对象 */
export type StyleObject = Record<string, string | number>

/**
 * 安全数值归一：legacy schema 的数值字段可能是字符串或脏值。
 * 与 mini 端 toNumber 语义一致 —— 非有限数值一律回退 fallback，
 * 防止 `NaNrpx`/`NaNpx` 进入 CSS（漂移哨兵：三端统一走此语义）。
 */
function num(value: unknown, fallback: number): number {
  if (typeof value === 'number') return Number.isFinite(value) ? value : fallback
  if (typeof value !== 'string' || value.trim() === '') return fallback
  const parsed = Number(value)
  return Number.isFinite(parsed) ? parsed : fallback
}

/** 读取数值 prop：缺失走 BLOCK_DEFAULTS，脏值（无法解析的字符串/NaN）安全归零 */
function numProp(props: Props, key: string, type: BlockType): number {
  const raw = props[key]
  if (raw === undefined || raw === null || raw === '') return getBlockDefaultNumber(key, type)
  return num(raw, 0)
}

function getBlockDefaultNumber(key: string, type: BlockType): number {
  const value = getProp<number>({}, key, type)
  return typeof value === 'number' && Number.isFinite(value) ? value : 0
}

/**
 * 计算 Wrapper 外层样式
 */
export function computeWrapperStyle(props: Props, platform: Platform): StyleObject {
  const u = (v: number) => toUnit(v, platform)
  return {
    marginTop: u(num(props.marginTop, 0)),
    marginBottom: u(num(props.marginBottom, 0)),
    marginLeft: u(num(props.marginLeft, 0)),
    marginRight: u(num(props.marginRight, 0)),
    paddingTop: u(num(props.paddingTop, 0)),
    paddingBottom: u(num(props.paddingBottom, 0)),
    borderRadius: u(num(props.borderRadius, 0)),
    background: props.bgColor && props.bgColor !== 'transparent' ? props.bgColor as string : 'transparent',
    border: num(props.borderWidth, 0) > 0
      ? `${toNum(num(props.borderWidth, 0), platform)}${platform === 'admin' ? 'px' : 'rpx'} solid ${props.borderColor || '#e8e8e8'}`
      : 'none',
    overflow: 'hidden',
  }
}

/**
 * 文本组件样式
 * padding 与小程序端历史渲染保持一致（上下 8 / 左右 12 设计单位），
 * admin 画布同步补齐，消除两端文本块留白漂移。
 */
export function computeTextStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'text'
  const u = (v: number) => toUnit(v, platform)
  return {
    fontSize: toUnit(getProp<number>(props, 'fontSize', type), platform),
    color: getProp<string>(props, 'color', type),
    fontWeight: getProp<string>(props, 'fontWeight', type),
    textAlign: getProp<string>(props, 'textAlign', type),
    lineHeight: num(props.lineHeight, 1.6),
    letterSpacing: u(num(props.letterSpacing, 0)),
    padding: `${u(num(props.paddingTop, 8))} ${u(12)}`,
    wordBreak: 'break-word',
  }
}

/**
 * 图片组件样式
 */
export function computeImageStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'image'
  const mode = getProp<string>(props, 'mode', type)
  const objectFitMap: Record<string, string> = {
    aspectFill: 'cover',
    aspectFit: 'contain',
    center: 'contain',
    scaleToFill: 'fill',
  }
  return {
    width: (props.width as string) || '100%',
    height: toUnit(numProp(props, 'height', type), platform),
    borderRadius: toUnit(numProp(props, 'borderRadius', type), platform),
    objectFit: objectFitMap[mode] || 'cover',
    display: 'block',
  }
}

/**
 * 按钮组件样式
 */
export function computeButtonStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'button'
  const u = (v: number) => toUnit(v, platform)
  return {
    width: props.fullWidth ? '100%' : 'auto',
    padding: `${u(8)} ${u(24)}`,
    background: getProp<string>(props, 'bgColor', type) || '#4f46e5',
    color: getProp<string>(props, 'textColor', type) || '#fff',
    border: 'none',
    borderRadius: props.round ? u(24) : u(6),
    fontSize: toUnit(numProp(props, 'fontSize', type), platform),
    fontWeight: props.bold ? 'bold' : 'normal',
  }
}

/**
 * 分割线组件样式
 */
export function computeDividerStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'divider'
  const color = getProp<string>(props, 'color', type)
  const dashed = getProp<boolean>(props, 'dashed', type)
  return {
    height: toUnit(numProp(props, 'height', type), platform),
    background: dashed ? 'none' : color,
    margin: `${toUnit(numProp(props, 'margin', type), platform)} 0`,
    borderTop: dashed ? `${toUnit(1, platform)} dashed ${color}` : 'none',
  }
}

/**
 * 间距组件样式
 */
export function computeSpacerStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'spacer'
  return {
    height: toUnit(numProp(props, 'height', type), platform),
    background: getProp<string>(props, 'bgColor', type),
  }
}

/**
 * 卡片容器 body padding
 */
export function computeCardBodyPadding(props: Props, platform: Platform): string {
  return toUnit(numProp(props, 'bodyPadding', 'card'), platform)
}

/**
 * 公告栏样式
 */
export function computeNoticeStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'notice'
  const u = (v: number) => toUnit(v, platform)
  return {
    background: getProp<string>(props, 'bgColor', type),
    padding: `${u(8)} ${u(12)}`,
    display: 'flex',
    alignItems: 'center',
    gap: u(8),
  }
}

/**
 * 搜索栏样式
 */
export function computeSearchBarStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'search-bar'
  const u = (v: number) => toUnit(v, platform)
  const shape = getProp<string>(props, 'shape', type)
  return {
    background: getProp<string>(props, 'bgColor', type),
    borderRadius: shape === 'round' ? u(20) : u(4),
    padding: `${u(8)} ${u(16)}`,
    display: 'flex',
    alignItems: 'center',
    gap: u(8),
  }
}

/**
 * 宫格导航容器样式
 */
export function computeGridStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'grid'
  const columns = numProp(props, 'columns', type)
  return {
    display: 'grid',
    gridTemplateColumns: `repeat(${columns}, 1fr)`,
    gap: toUnit(8, platform),
  }
}

/**
 * 图片组 grid 布局样式
 */
export function computeImageGroupGridStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'image-group'
  const columns = numProp(props, 'columns', type)
  const gap = numProp(props, 'gap', type)
  return {
    display: 'grid',
    gridTemplateColumns: `repeat(${columns}, 1fr)`,
    gap: toUnit(gap, platform),
  }
}

/**
 * 标签页容器样式（补齐：此前仅 mini 端手写）
 */
export function computeTabsContainerStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'tabs'
  const u = (v: number) => toUnit(v, platform)
  const tabType = getProp<string>(props, 'type', type)
  const base: StyleObject = {
    display: 'flex',
    background: getProp<string>(props, 'bgColor', type),
    borderBottom: `${toUnit(1, platform)} solid #f0f0f0`,
  }
  if (tabType === 'card') {
    base.padding = `${u(8)} ${u(12)}`
    base.gap = u(4)
  } else if (tabType === 'pill') {
    base.padding = `${u(10)} ${u(12)}`
    base.gap = u(6)
    base.justifyContent = 'center'
  }
  return base
}

/**
 * 标签页单个标签样式（activeIndex 由渲染端状态决定）
 */
export function computeTabItemStyle(props: Props, activeIndex: number, index: number, platform: Platform): StyleObject {
  const type: BlockType = 'tabs'
  const u = (v: number) => toUnit(v, platform)
  const tabType = getProp<string>(props, 'type', type)
  const isActive = activeIndex === index
  const activeColor = getProp<string>(props, 'activeColor', type)
  const inactiveColor = getProp<string>(props, 'inactiveColor', type)
  const base: StyleObject = {
    padding: `${u(12)} ${u(16)}`,
    fontSize: toUnit(14, platform),
    whiteSpace: 'nowrap',
    cursor: 'pointer',
  }
  if (tabType === 'card') {
    base.fontWeight = isActive ? 'bold' : 'normal'
    base.color = isActive ? '#fff' : inactiveColor
    base.background = isActive ? activeColor : 'transparent'
    base.borderRadius = u(4)
  } else if (tabType === 'pill') {
    base.fontWeight = isActive ? 'bold' : 'normal'
    base.color = isActive ? '#fff' : inactiveColor
    base.background = isActive ? activeColor : '#f0f0f0'
    base.borderRadius = u(20)
  } else {
    base.fontWeight = isActive ? 'bold' : 'normal'
    base.color = isActive ? activeColor : inactiveColor
    base.borderBottom = `${toUnit(2, platform)} solid ${isActive ? activeColor : 'transparent'}`
  }
  return base
}

// ==================== Utility 组件样式计算 ====================

/**
 * 天气组件样式
 */
export function computeWeatherStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'weather'
  const u = (v: number) => toUnit(v, platform)
  const variant = getProp<string>(props, 'variant', type)
  const isGradient = variant === 'glass' || variant === 'detailed'
  return {
    background: isGradient ? 'transparent' : getProp<string>(props, 'bgColor', type),
    borderRadius: u(numProp(props, 'borderRadius', type)),
    padding: `${u(numProp(props, 'paddingTop', type))} ${u(16)}`,
    boxShadow: variant === 'horizontal' ? `0 ${u(2)} ${u(12)} rgba(0,0,0,0.06)` : 'none',
  }
}

/**
 * 进度条组件样式
 */
export function computeProgressBarStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'progress-bar'
  const u = (v: number) => toUnit(v, platform)
  const value = numProp(props, 'value', type)
  const max = numProp(props, 'max', type)
  const percent = Math.min(100, Math.max(0, ((Number(value) || 0) / (Number(max) || 100)) * 100))
  const barColor = getProp<string>(props, 'barColor', type)
  const barColorTo = getProp<string>(props, 'barColorTo', type)
  const striped = getProp<boolean>(props, 'striped', type)
  const animated = getProp<boolean>(props, 'animated', type)
  let background = `linear-gradient(90deg, ${barColor}, ${barColorTo})`
  if (striped) {
    const stripeColor1 = `${barColor}cc`
    const stripeColor2 = `${barColor}99`
    background = `repeating-linear-gradient(45deg, ${stripeColor1}, ${stripeColor1} ${u(4)}, ${stripeColor2} ${u(4)}, ${stripeColor2} ${u(8)})`
  }
  return {
    width: percent + '%',
    height: '100%',
    borderRadius: u(numProp(props, 'borderRadius', type)),
    background,
    transition: animated ? 'width 0.8s ease' : 'width 0.6s ease',
  }
}

/**
 * 圆环进度组件样式
 */
export function computeProgressRingStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'progress-ring'
  const size = toUnit(numProp(props, 'size', type), platform)
  const value = numProp(props, 'value', type)
  const max = numProp(props, 'max', type)
  const percent = Math.min(100, Math.max(0, ((Number(value) || 0) / (Number(max) || 100)) * 100))
  const ringColor = getProp<string>(props, 'ringColor', type)
  const trackColor = getProp<string>(props, 'trackColor', type)
  return {
    width: size,
    height: size,
    borderRadius: '50%',
    background: `conic-gradient(${ringColor} ${percent}%, ${trackColor} ${percent}%)`,
    position: 'absolute',
    top: '0',
    left: '0',
  }
}

/**
 * 圆环进度内部镂空样式
 */
export function computeProgressRingInnerStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'progress-ring'
  const size = numProp(props, 'size', type)
  const stroke = numProp(props, 'strokeWidth', type)
  const innerSize = toUnit(size - stroke * 2, platform)
  const bgColor = props.bgColor && props.bgColor !== 'transparent' ? props.bgColor as string : '#f5f5f5'
  return {
    width: innerSize,
    height: innerSize,
    borderRadius: '50%',
    background: bgColor,
    position: 'absolute',
    top: toUnit(stroke, platform),
    left: toUnit(stroke, platform),
  }
}

/**
 * 统计卡片组件样式
 */
export function computeStatCardStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'stat-card'
  const u = (v: number) => toUnit(v, platform)
  return {
    background: `linear-gradient(135deg, ${getProp<string>(props, 'gradientFrom', type)}, ${getProp<string>(props, 'gradientTo', type)})`,
    borderRadius: u(numProp(props, 'borderRadius', type)),
    padding: `${u(numProp(props, 'paddingTop', type))} ${u(20)}`,
    boxShadow: `0 ${u(4)} ${u(20)} rgba(0,0,0,0.1)`,
  }
}

/**
 * 标签云单个标签样式
 */
export function computeTagStyle(tag: Props, props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'tag-cloud'
  const u = (v: number) => toUnit(v, platform)
  const tagColor = (tag.color as string) || '#4f46e5'
  const tagBg = getProp<string>(props, 'tagBg', type)
  const tagBorder = getProp<boolean>(props, 'tagBorder', type)
  const gap = numProp(props, 'gap', type)
  return {
    display: 'inline-block',
    padding: `${u(4)} ${u(12)}`,
    fontSize: toUnit(numProp(props, 'textSize', type), platform),
    color: tagColor,
    background: tagBg && tagBg !== 'transparent' ? tagBg : (tagBorder ? 'transparent' : tagColor + '15'),
    border: tagBorder ? `${u(1)} solid ${tagColor}` : 'none',
    borderRadius: u(numProp(props, 'tagRadius', type)),
    marginRight: u(gap),
    marginBottom: u(gap),
  }
}

/**
 * 悬浮按钮样式
 */
export function computeFloatButtonStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'float-button'
  const u = (v: number) => toUnit(v, platform)
  const position = getProp<string>(props, 'position', type)
  const offsetBottom = numProp(props, 'offsetBottom', type)
  const offsetSide = numProp(props, 'offsetSide', type)
  const size = numProp(props, 'size', type)
  const pos: StyleObject = { position: 'fixed', zIndex: 999 }
  if (position === 'bottom-right') { pos.bottom = u(offsetBottom); pos.right = u(offsetSide) }
  else if (position === 'bottom-left') { pos.bottom = u(offsetBottom); pos.left = u(offsetSide) }
  else if (position === 'top-right') { pos.top = u(offsetBottom); pos.right = u(offsetSide) }
  else if (position === 'top-left') { pos.top = u(offsetBottom); pos.left = u(offsetSide) }
  pos.width = u(size)
  pos.height = u(size)
  pos.borderRadius = '50%'
  pos.background = props.bgColor as string || '#4f46e5'
  pos.display = 'flex'
  pos.alignItems = 'center'
  pos.justifyContent = 'center'
  pos.boxShadow = `0 ${u(4)} ${u(12)} rgba(0,0,0,0.2)`
  return pos
}
