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
