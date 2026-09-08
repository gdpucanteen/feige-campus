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
 * 计算 Wrapper 外层样式
 */
export function computeWrapperStyle(props: Props, platform: Platform): StyleObject {
  const u = (v: number) => toUnit(v, platform)
  return {
    marginTop: u((props.marginTop as number) || 0),
    marginBottom: u((props.marginBottom as number) || 0),
    marginLeft: u((props.marginLeft as number) || 0),
    marginRight: u((props.marginRight as number) || 0),
    paddingTop: u((props.paddingTop as number) || 0),
    paddingBottom: u((props.paddingBottom as number) || 0),
    borderRadius: u((props.borderRadius as number) || 0),
    background: props.bgColor && props.bgColor !== 'transparent' ? props.bgColor as string : 'transparent',
    border: ((props.borderWidth as number) || 0) > 0
      ? `${toNum((props.borderWidth as number), platform)}${platform === 'admin' ? 'px' : 'rpx'} solid ${props.borderColor || '#e8e8e8'}`
      : 'none',
    overflow: 'hidden',
  }
}

/**
 * 文本组件样式
 */
export function computeTextStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'text'
  return {
    fontSize: toUnit(getProp<number>(props, 'fontSize', type), platform),
    color: getProp<string>(props, 'color', type),
    fontWeight: getProp<string>(props, 'fontWeight', type),
    textAlign: getProp<string>(props, 'textAlign', type),
    lineHeight: getProp<number>(props, 'lineHeight', type),
    letterSpacing: toUnit(getProp<number>(props, 'letterSpacing', type), platform),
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
    height: toUnit(getProp<number>(props, 'height', type), platform),
    borderRadius: toUnit(getProp<number>(props, 'borderRadius', type), platform),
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
    background: (props.bgColor as string) || '#4f46e5',
    color: (props.textColor as string) || '#fff',
    border: 'none',
    borderRadius: props.round ? u(24) : u(6),
    fontSize: toUnit(getProp<number>(props, 'fontSize', type), platform),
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
    height: toUnit(getProp<number>(props, 'height', type), platform),
    background: dashed ? 'none' : color,
    margin: `${toUnit(getProp<number>(props, 'margin', type), platform)} 0`,
    borderTop: dashed ? `${toUnit(1, platform)} dashed ${color}` : 'none',
  }
}

/**
 * 间距组件样式
 */
export function computeSpacerStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'spacer'
  return {
    height: toUnit(getProp<number>(props, 'height', type), platform),
    background: getProp<string>(props, 'bgColor', type),
  }
}

/**
 * 卡片容器 body padding
 */
export function computeCardBodyPadding(props: Props, platform: Platform): string {
  return toUnit(getProp<number>(props, 'bodyPadding', 'card'), platform)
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
  const columns = getProp<number>(props, 'columns', type)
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
  const columns = getProp<number>(props, 'columns', type)
  const gap = getProp<number>(props, 'gap', type)
  return {
    display: 'grid',
    gridTemplateColumns: `repeat(${columns}, 1fr)`,
    gap: toUnit(gap, platform),
  }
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
    borderRadius: u(getProp<number>(props, 'borderRadius', type)),
    padding: `${u(getProp<number>(props, 'paddingTop', type))} ${u(16)}`,
    boxShadow: variant === 'horizontal' ? `0 ${u(2)} ${u(12)} rgba(0,0,0,0.06)` : 'none',
  }
}

/**
 * 进度条组件样式
 */
export function computeProgressBarStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'progress-bar'
  const u = (v: number) => toUnit(v, platform)
  const value = getProp<number>(props, 'value', type)
  const max = getProp<number>(props, 'max', type)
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
    borderRadius: u(getProp<number>(props, 'borderRadius', type)),
    background,
    transition: animated ? 'width 0.8s ease' : 'width 0.6s ease',
  }
}

/**
 * 圆环进度组件样式
 */
export function computeProgressRingStyle(props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'progress-ring'
  const size = toUnit(getProp<number>(props, 'size', type), platform)
  const value = getProp<number>(props, 'value', type)
  const max = getProp<number>(props, 'max', type)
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
  const size = getProp<number>(props, 'size', type)
  const stroke = getProp<number>(props, 'strokeWidth', type)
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
    borderRadius: u(getProp<number>(props, 'borderRadius', type)),
    padding: `${u(getProp<number>(props, 'paddingTop', type))} ${u(20)}`,
    boxShadow: `0 ${u(4)} ${u(20)} rgba(0,0,0,0.1)`,
  }
}

/**
 * 标签云单个标签样式
 */
export function computeTagStyle(tag: Props, props: Props, platform: Platform): StyleObject {
  const type: BlockType = 'tag-cloud'
  const u = (v: number) => toUnit(v, platform)
  const tagColor = (tag.color as string) || getProp<string>(props, 'textColor' as string, type) || '#4f46e5'
  const tagBg = getProp<string>(props, 'tagBg', type)
  const tagBorder = getProp<boolean>(props, 'tagBorder', type)
  const gap = getProp<number>(props, 'gap', type)
  return {
    display: 'inline-block',
    padding: `${u(4)} ${u(12)}`,
    fontSize: toUnit(getProp<number>(props, 'textSize', type), platform),
    color: tagColor,
    background: tagBg && tagBg !== 'transparent' ? tagBg : (tagBorder ? 'transparent' : tagColor + '15'),
    border: tagBorder ? `${u(1)} solid ${tagColor}` : 'none',
    borderRadius: u(getProp<number>(props, 'tagRadius', type)),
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
  const offsetBottom = getProp<number>(props, 'offsetBottom', type)
  const offsetSide = getProp<number>(props, 'offsetSide', type)
  const size = getProp<number>(props, 'size', type)
  const pos: Record<string, string | number> = { position: 'fixed', zIndex: 999 }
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
